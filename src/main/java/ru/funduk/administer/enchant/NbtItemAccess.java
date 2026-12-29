package ru.funduk.administer.enchant;

import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.function.Predicate;

/**
 * Доступ к NBT предмета через рефлексию без жёсткой привязки к NMS-версии.
 *
 * Позволяет записывать ПРОИЗВОЛЬНЫЕ идентификаторы зачарований (включая modid:enchant
 * из Forge-модов на Mohist) и ПРОИЗВОЛЬНЫЕ уровни до 255, минуя ограничения
 * Bukkit ItemMeta (конфликты, максимальный уровень, список допустимых предметов).
 *
 * Поиск методов идёт по сигнатурам, а не по именам, поэтому код работает и на
 * Mojang-mapped, и на реобфускарованных сборках CraftBukkit / Mohist.
 */
public final class NbtItemAccess {

    private static final String[] VERSION_PACKAGES = {
            "org.bukkit.craftbukkit.v1_20_R1",
            "org.bukkit.craftbukkit.v1_20_R2",
            "org.bukkit.craftbukkit.v1_20_R3",
            "org.bukkit.craftbukkit.v1_20_R4"
    };

    public static final String ENCHANTMENTS_KEY = "Enchantments";
    public static final String STORED_ENCHANTMENTS_KEY = "StoredEnchantments";

    private final boolean available;
    private String error;

    private Class<?> craftItemStackClass;
    private Method asNmsCopy;
    private Method asBukkitCopy;
    private Method asCraftMirror;
    private Method itemGetTag;
    private Method itemAddTag;

    private Class<?> compoundClass;
    private Class<?> listClass;
    private Class<?> tagClass;
    private Constructor<?> compoundConstructor;
    private Constructor<?> listConstructor;

    private Method compoundGetCompound;
    private Method compoundPutTag;
    private Method compoundRemove;
    private Method compoundGetString;
    private Method compoundGetShort;
    private Method compoundPutString;
    private Method compoundPutShort;
    private Method compoundGetListByType;
    private Method compoundGetList;

    private Method listSize;
    private Method listAdd;
    private Method listRemove;
    private Method listGetCompound;

    public NbtItemAccess() {
        boolean ok = false;
        try {
            init();
            ok = true;
        } catch (Throwable ex) {
            this.error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
        }
        this.available = ok;
    }

    public boolean isAvailable() {
        return available;
    }

    public String getError() {
        return error;
    }

    private void init() throws Exception {
        for (String pkg : VERSION_PACKAGES) {
            try {
                craftItemStackClass = Class.forName(pkg + ".inventory.CraftItemStack");
                break;
            } catch (ClassNotFoundException ignored) {
                // Пробуем следующую версию
            }
        }
        if (craftItemStackClass == null) {
            throw new IllegalStateException("CraftItemStack class not found");
        }

        asNmsCopy = findOptionalMethod(craftItemStackClass, m -> m.getName().equals("asNMSCopy")
                && Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0].isAssignableFrom(ItemStack.class));
        if (asNmsCopy == null) {
            asNmsCopy = findMethod(craftItemStackClass, m -> Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(ItemStack.class)
                    && !ItemStack.class.isAssignableFrom(m.getReturnType())
                    && m.getReturnType() != void.class
                    && !m.getReturnType().isPrimitive());
        }
        asNmsCopy.setAccessible(true);

        Class<?> nmsItemClass = asNmsCopy.getReturnType();
        asBukkitCopy = findOptionalMethod(craftItemStackClass, m -> m.getName().equals("asBukkitCopy")
                && Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0].isAssignableFrom(nmsItemClass)
                && ItemStack.class.isAssignableFrom(m.getReturnType()));
        if (asBukkitCopy == null) {
            asBukkitCopy = findMethod(craftItemStackClass, m -> Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(nmsItemClass)
                    && ItemStack.class.isAssignableFrom(m.getReturnType()));
        }
        asBukkitCopy.setAccessible(true);

        // asCraftMirror оборачивает NMS-предмет напрямую, НЕ пересобирая ItemMeta.
        // Это критично: asBukkitCopy пересобирает ItemMeta и теряет модные зачарования,
        // которых нет в Bukkit-реестре Enchantment.
        asCraftMirror = findOptionalMethod(craftItemStackClass, m -> m.getName().equals("asCraftMirror")
                && Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0].isAssignableFrom(nmsItemClass)
                && ItemStack.class.isAssignableFrom(m.getReturnType()));
        if (asCraftMirror != null) {
            asCraftMirror.setAccessible(true);
        }

        // CompoundTag: возвращается методом nmsItem.getTag()
        itemGetTag = findMethod(nmsItemClass, m -> m.getParameterCount() == 0
                && m.getReturnType().getName().endsWith("CompoundTag"));
        itemGetTag.setAccessible(true);
        compoundClass = itemGetTag.getReturnType();
        tagClass = null;
        for (Class<?> iface : compoundClass.getInterfaces()) {
            if (iface.getSimpleName().equals("Tag")) {
                tagClass = iface;
                break;
            }
        }
        if (tagClass == null) {
            tagClass = compoundClass.getSuperclass();
        }

        itemAddTag = findOptionalMethod(nmsItemClass, m -> m.getName().equals("setTag")
                && !Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0].isAssignableFrom(compoundClass));
        if (itemAddTag == null) {
            itemAddTag = findMethod(nmsItemClass, m -> !Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(compoundClass)
                    && m.getReturnType() == void.class);
        }
        itemAddTag.setAccessible(true);

        compoundConstructor = compoundClass.getDeclaredConstructor();
        compoundConstructor.setAccessible(true);

        String nbtPackage = compoundClass.getPackage().getName();
        listClass = Class.forName(nbtPackage + ".ListTag");
        listConstructor = listClass.getDeclaredConstructor();
        listConstructor.setAccessible(true);

        compoundGetCompound = findMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && compoundClass.isAssignableFrom(m.getReturnType()));
        compoundGetCompound.setAccessible(true);

        compoundPutTag = findMethod(compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1].isAssignableFrom(tagClass)
                && m.getParameterTypes()[1] != String.class);
        compoundPutTag.setAccessible(true);

        compoundRemove = findMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && (m.getReturnType() == void.class || m.getReturnType().isAssignableFrom(tagClass))
                && m != compoundGetCompound);
        compoundRemove.setAccessible(true);

        compoundGetString = findMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && m.getReturnType() == String.class);
        compoundGetString.setAccessible(true);

        compoundGetShort = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && m.getReturnType() == short.class);
        if (compoundGetShort == null) {
            compoundGetShort = findMethod(compoundClass, m -> m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == String.class
                    && m.getReturnType() == int.class);
        }
        compoundGetShort.setAccessible(true);

        compoundPutString = findMethod(compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1] == String.class);
        compoundPutString.setAccessible(true);

        compoundPutShort = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1] == short.class);
        if (compoundPutShort == null) {
            compoundPutShort = findMethod(compoundClass, m -> m.getParameterCount() == 2
                    && m.getParameterTypes()[0] == String.class
                    && m.getParameterTypes()[1] == int.class
                    && m.getReturnType().getSimpleName().toLowerCase(java.util.Locale.ROOT).contains("short"));
        }
        compoundPutShort.setAccessible(true);

        compoundGetListByType = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1] == int.class
                && m.getReturnType().isAssignableFrom(listClass));
        if (compoundGetListByType != null) {
            compoundGetListByType.setAccessible(true);
        }
        compoundGetList = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && m.getReturnType().isAssignableFrom(listClass));
        if (compoundGetList != null) {
            compoundGetList.setAccessible(true);
        }

        listSize = findMethod(listClass, m -> m.getParameterCount() == 0 && m.getReturnType() == int.class);
        listSize.setAccessible(true);

        listAdd = findOptionalMethod(listClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == int.class
                && m.getParameterTypes()[1].isAssignableFrom(tagClass));
        if (listAdd == null) {
            listAdd = findMethod(listClass, m -> m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(tagClass));
        }
        listAdd.setAccessible(true);

        listRemove = findMethod(listClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == int.class);
        listRemove.setAccessible(true);

        listGetCompound = findMethod(listClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == int.class
                && compoundClass.isAssignableFrom(m.getReturnType()));
        listGetCompound.setAccessible(true);
    }

    public Object toNms(ItemStack item) {
        return invoke(asNmsCopy, null, item);
    }

    public ItemStack toBukkit(Object nmsItem) {
        if (asCraftMirror != null) {
            return (ItemStack) invoke(asCraftMirror, null, nmsItem);
        }
        return (ItemStack) invoke(asBukkitCopy, null, nmsItem);
    }

    public Object invokeGetTag(Object nmsItem) {
        return invoke(itemGetTag, nmsItem);
    }

    public Object getOrCreateCompound(Object nmsItem) {
        Object tag = invoke(itemGetTag, nmsItem);
        if (tag == null) {
            tag = newCompound();
            invoke(itemAddTag, nmsItem, tag);
        }
        return tag;
    }

    public Object newCompound() {
        return construct(compoundConstructor);
    }

    public Object newList() {
        return construct(listConstructor);
    }

    public Object getCompound(Object compound, String key) {
        return invoke(compoundGetCompound, compound, key);
    }

    public Object getOrCreateCompound(Object compound, String key) {
        Object result = getCompound(compound, key);
        if (result == null) {
            result = newCompound();
            putTag(compound, key, result);
        }
        return result;
    }

    public void putTag(Object compound, String key, Object tag) {
        invoke(compoundPutTag, compound, key, tag);
    }

    public void removeKey(Object compound, String key) {
        invoke(compoundRemove, compound, key);
    }

    public String getString(Object compound, String key) {
        return (String) invoke(compoundGetString, compound, key);
    }

    public short getShort(Object compound, String key) {
        Object value = invoke(compoundGetShort, compound, key);
        return value == null ? 0 : ((Number) value).shortValue();
    }

    public void putString(Object compound, String key, String value) {
        invoke(compoundPutString, compound, key, value);
    }

    public void putShort(Object compound, String key, short value) {
        if (compoundPutShort.getParameterTypes()[1] == short.class) {
            invoke(compoundPutShort, compound, key, value);
        } else {
            invoke(compoundPutShort, compound, key, (int) value);
        }
    }

    public Object getList(Object compound, String key) {
        if (compoundGetListByType != null) {
            Object result = invoke(compoundGetListByType, compound, key, 10);
            if (result != null) {
                return result;
            }
        }
        if (compoundGetList != null) {
            return invoke(compoundGetList, compound, key);
        }
        return null;
    }

    public int listSize(Object list) {
        Object result = invoke(listSize, list);
        return result == null ? 0 : (Integer) result;
    }

    public void listAdd(Object list, Object entry) {
        if (listAdd.getParameterCount() == 2) {
            invoke(listAdd, list, listSize(list), entry);
        } else {
            invoke(listAdd, list, entry);
        }
    }

    public void listRemove(Object list, int index) {
        invoke(listRemove, list, index);
    }

    public Object listGetCompound(Object list, int index) {
        return invoke(listGetCompound, list, index);
    }

    private static Method findMethod(Class<?> clazz, Predicate<Method> predicate) throws NoSuchMethodException {
        Method found = findOptionalMethod(clazz, predicate);
        if (found == null) {
            throw new NoSuchMethodException("Подходящий метод не найден в " + clazz.getName());
        }
        return found;
    }

    private static boolean isObjectMethod(Method method) {
        return method.getDeclaringClass() == Object.class
                || method.getName().equals("hashCode")
                || method.getName().equals("toString")
                || method.getName().equals("equals")
                || method.getName().equals("getClass");
    }

    private static Method findOptionalMethod(Class<?> clazz, Predicate<Method> predicate) {
        for (Method method : clazz.getMethods()) {
            if (!isObjectMethod(method) && predicate.test(method)) {
                return method;
            }
        }
        for (Method method : clazz.getDeclaredMethods()) {
            if (!isObjectMethod(method) && predicate.test(method)) {
                return method;
            }
        }
        return null;
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (IllegalAccessException | InvocationTargetException ex) {
            throw new IllegalStateException("Ошибка вызова " + method.getName() + ": " + ex.getMessage(), ex);
        }
    }

    private static Object construct(Constructor<?> constructor) {
        try {
            return constructor.newInstance();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Ошибка создания " + constructor.getDeclaringClass().getName(), ex);
        }
    }

    /** Отладочная информация о найденных методах (только для консоли). */
    public String describe() {
        return "CraftItemStack=" + (craftItemStackClass == null ? "null" : craftItemStackClass.getName())
                + ", getTag=" + (itemGetTag == null ? "null" : itemGetTag.getName())
                + ", compound=" + (compoundClass == null ? "null" : compoundClass.getName())
                + ", list=" + (listClass == null ? "null" : listClass.getName())
                + ", put=" + (compoundPutTag == null ? "null" : compoundPutTag.getName())
                + ", putString=" + (compoundPutString == null ? "null" : compoundPutString.getName())
                + ", getList=" + (compoundGetListByType == null ? "null" : compoundGetListByType.getName())
                + ", mirror=" + (asCraftMirror == null ? "null" : asCraftMirror.getName())
                + ", addTag=" + (itemAddTag == null ? "null" : itemAddTag.getName());
    }
}
