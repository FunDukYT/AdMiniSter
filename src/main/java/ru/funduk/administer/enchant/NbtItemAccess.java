package ru.funduk.administer.enchant;

import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Доступ к NBT предмета через рефлексию без привязки к маппингу NMS.
 *
 * Поддерживает как Mojang-имена (Spigot/Paper: CompoundTag, ListTag, Tag),
 * так и SRG/Forge-имена (Mohist: NBTTagCompound, NBTTagList, NBTBase).
 *
 * Позволяет записывать ПРОИЗВОЛЬНЫЕ идентификаторы зачарований (включая modid:enchant
 * из Forge-модов), уровни 1..255, конфликтующие зачарования, а также имя/lore
 * без курсива — минуя ограничения Bukkit ItemMeta.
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
    private Method itemSetTag;
    private Field itemTagField;
    private String tagFieldCandidates = "";
    private Field craftItemHandleField;

    private Class<?> compoundClass;
    private Class<?> baseTagClass;
    private Class<?> listClass;
    private Constructor<?> compoundConstructor;
    private Constructor<?> listConstructor;

    private Method compoundGetTag;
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
    private Field listEntriesField;
    private Field listTypeField;
    private Method tagGetId;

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
            asNmsCopy = findMethod("asNMSCopy", craftItemStackClass, m -> Modifier.isStatic(m.getModifiers())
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
            asBukkitCopy = findMethod("asBukkitCopy", craftItemStackClass, m -> Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(nmsItemClass)
                    && ItemStack.class.isAssignableFrom(m.getReturnType()));
        }
        asBukkitCopy.setAccessible(true);

        // asCraftMirror оборачивает NMS-предмет напрямую, НЕ пересобирая ItemMeta.
        asCraftMirror = findOptionalMethod(craftItemStackClass, m -> m.getName().equals("asCraftMirror")
                && Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0].isAssignableFrom(nmsItemClass)
                && ItemStack.class.isAssignableFrom(m.getReturnType()));
        if (asCraftMirror != null) {
            asCraftMirror.setAccessible(true);
        }

        // === 1. Класс CompoundTag / NBTTagCompound ===
        // Ищем по полю тега в ItemStack (самый надёжный способ при любом маппинге),
        // затем по известным именам классов, затем по методу getTag().
        List<Field> compoundFields = new ArrayList<>();
        for (Field field : allFields(nmsItemClass)) {
            if (!Modifier.isStatic(field.getModifiers())
                    && inNbtPackage(field.getType())
                    && field.getType().getSimpleName().toLowerCase(Locale.ROOT).contains("compound")) {
                compoundFields.add(field);
            }
        }
        tagFieldCandidates = compoundFields.stream().map(Field::getName).collect(java.util.stream.Collectors.joining(","));
        // У Forge/Mohist в ItemStack может быть поле capNBT (для capability),
        // которое для обычных предметов всегда null. Нужен именно тег 'tag'.
        for (Field field : compoundFields) {
            if (field.getName().equals("tag")) {
                itemTagField = field;
                break;
            }
        }
        if (itemTagField == null) {
            for (Field field : compoundFields) {
                if (!field.getName().toLowerCase(Locale.ROOT).contains("cap")) {
                    itemTagField = field;
                    break;
                }
            }
        }
        if (itemTagField == null && !compoundFields.isEmpty()) {
            itemTagField = compoundFields.get(0);
        }
        if (itemTagField != null) {
            itemTagField.setAccessible(true);
            compoundClass = itemTagField.getType();
        }
        if (compoundClass == null) {
            for (String name : new String[]{"net.minecraft.nbt.CompoundTag", "net.minecraft.nbt.NBTTagCompound"}) {
                try {
                    compoundClass = Class.forName(name);
                    break;
                } catch (ClassNotFoundException ignored) {
                    // Следующее имя
                }
            }
        }
        if (compoundClass == null) {
            itemGetTag = findOptionalMethod(nmsItemClass, m -> m.getParameterCount() == 0
                    && inNbtPackage(m.getReturnType())
                    && m.getReturnType().getSimpleName().toLowerCase(Locale.ROOT).contains("compound"));
            if (itemGetTag == null) {
                throw new IllegalStateException("CompoundTag/NBTTagCompound class not found in "
                        + nmsItemClass.getName());
            }
            itemGetTag.setAccessible(true);
            compoundClass = itemGetTag.getReturnType();
        }

        // CraftItemStack.handle указывает на ЖИВОЙ NMS ItemStack внутри инвентаря.
        for (Field field : allFields(craftItemStackClass)) {
            if (!Modifier.isStatic(field.getModifiers())
                    && nmsItemClass.isAssignableFrom(field.getType())) {
                craftItemHandleField = field;
                craftItemHandleField.setAccessible(true);
                break;
            }
        }

        String nbtPackage = compoundClass.getPackage().getName();

        // Поле tag однозначно; методы getTag()/setTag(CompoundTag) на обфусцированном
        // Mohist неотличимы от getTagClone()/load()/processEnchantOrder() по сигнатуре,
        // поэтому используем поле как основной путь, а методы — только если поля нет.
        if (itemTagField == null) {
            itemGetTag = findOptionalMethod(nmsItemClass, m -> m.getName().equals("getTag")
                    && !Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 0
                    && compoundClass.isAssignableFrom(m.getReturnType()));
            if (itemGetTag == null) {
                itemGetTag = findOptionalMethod(nmsItemClass, m -> !Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 0
                        && compoundClass.isAssignableFrom(m.getReturnType()));
            }
            if (itemGetTag != null) {
                itemGetTag.setAccessible(true);
            }
            itemSetTag = findOptionalMethod(nmsItemClass, m -> m.getName().equals("setTag")
                    && !Modifier.isStatic(m.getModifiers())
                    && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isAssignableFrom(compoundClass));
            if (itemSetTag != null) {
                itemSetTag.setAccessible(true);
            }
        }
        if (itemGetTag == null && itemTagField == null) {
            throw new IllegalStateException("Neither getTag() nor tag field found in " + nmsItemClass.getName());
        }
        if (itemSetTag == null && itemTagField == null) {
            throw new IllegalStateException("Neither setTag() nor tag field found in " + nmsItemClass.getName());
        }

        // === 2. Базовый тип NBT-тега (Tag / ITag / NBTBase) ===
        baseTagClass = discoverBaseTagClass(compoundClass);
        if (baseTagClass == null) {
            throw new IllegalStateException("Base NBT tag type not found for " + compoundClass.getName());
        }

        // === 3. Класс списка тегов (ListTag / NBTTagList) ===
        listClass = discoverListClass(compoundClass, nbtPackage, baseTagClass);
        if (listClass == null) {
            throw new IllegalStateException("ListTag/NBTTagList class not found");
        }

        compoundConstructor = compoundClass.getDeclaredConstructor();
        compoundConstructor.setAccessible(true);
        listConstructor = listClass.getDeclaredConstructor();
        listConstructor.setAccessible(true);

        compoundGetTag = findMethod("get(String)", compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && isGenericTagType(m.getReturnType()));
        compoundGetTag.setAccessible(true);

        compoundGetCompound = findMethod("getCompound(String)", compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && compoundClass.isAssignableFrom(m.getReturnType()));
        compoundGetCompound.setAccessible(true);

        compoundPutTag = findMethod("put(String, Tag)", compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && isGenericTagType(m.getParameterTypes()[1]));
        compoundPutTag.setAccessible(true);

        compoundRemove = findMethod("remove(String)", compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && (m.getReturnType() == void.class || isGenericTagType(m.getReturnType()))
                && m != compoundGetTag);
        compoundRemove.setAccessible(true);

        compoundGetString = findMethod("getString(String)", compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && m.getReturnType() == String.class);
        compoundGetString.setAccessible(true);

        compoundGetShort = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == String.class
                && m.getReturnType() == short.class);
        if (compoundGetShort == null) {
            compoundGetShort = findMethod("getShort(String)", compoundClass, m -> m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == String.class
                    && m.getReturnType() == int.class);
        }
        compoundGetShort.setAccessible(true);

        compoundPutString = findMethod("putString(String, String)", compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1] == String.class);
        compoundPutString.setAccessible(true);

        compoundPutShort = findOptionalMethod(compoundClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == String.class
                && m.getParameterTypes()[1] == short.class);
        if (compoundPutShort == null) {
            compoundPutShort = findMethod("putShort(String, int)", compoundClass, m -> m.getParameterCount() == 2
                    && m.getParameterTypes()[0] == String.class
                    && m.getParameterTypes()[1] == int.class
                    && m.getReturnType().getSimpleName().toLowerCase(Locale.ROOT).contains("short"));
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

        listSize = findMethod("size()", listClass, m -> m.getParameterCount() == 0 && m.getReturnType() == int.class);
        listSize.setAccessible(true);

        // У ListTag есть и add(int, Tag), и set(int, Tag) с одинаковыми параметрами.
        // add возвращает void/boolean, set возвращает сам Tag — отсекаем set по return type.
        listAdd = findOptionalMethod(listClass, m -> m.getParameterCount() == 2
                && m.getParameterTypes()[0] == int.class
                && isGenericTagType(m.getParameterTypes()[1])
                && (m.getReturnType() == void.class || m.getReturnType() == boolean.class));
        if (listAdd == null) {
            listAdd = findOptionalMethod(listClass, m -> m.getParameterCount() == 2
                    && m.getParameterTypes()[0] == int.class
                    && baseTagClass.isAssignableFrom(m.getParameterTypes()[1])
                    && (m.getReturnType() == void.class || m.getReturnType() == boolean.class));
        }
        if (listAdd == null) {
            listAdd = findMethod("add(Tag)", listClass, m -> m.getParameterCount() == 1
                    && baseTagClass.isAssignableFrom(m.getParameterTypes()[0])
                    && (m.getReturnType() == void.class || m.getReturnType() == boolean.class));
        }
        listAdd.setAccessible(true);

        listRemove = findOptionalMethod(listClass, m -> m.getName().contains("remove")
                && m.getParameterCount() == 1
                && m.getParameterTypes()[0] == int.class);
        if (listRemove == null) {
            listRemove = findMethod("remove(int)", listClass, m -> m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == int.class
                    && (m.getReturnType() == void.class || isGenericTagType(m.getReturnType())));
        }
        listRemove.setAccessible(true);

        listGetCompound = findMethod("getCompound(int)", listClass, m -> m.getParameterCount() == 1
                && m.getParameterTypes()[0] == int.class
                && compoundClass.isAssignableFrom(m.getReturnType()));
        listGetCompound.setAccessible(true);

        // Самый надёжный способ добавить элемент в ListTag — напрямую в его внутренний
        // java.util.List, минуя неоднозначные NMS-методы add(int, Tag) / set(int, Tag).
        for (Field field : allFields(listClass)) {
            if (!Modifier.isStatic(field.getModifiers()) && List.class.isAssignableFrom(field.getType())) {
                listEntriesField = field;
                listEntriesField.setAccessible(true);
                break;
            }
        }
        for (Field field : allFields(listClass)) {
            if (!Modifier.isStatic(field.getModifiers()) && field.getType() == byte.class) {
                listTypeField = field;
                listTypeField.setAccessible(true);
                break;
            }
        }
        tagGetId = findOptionalMethod(baseTagClass, m -> m.getParameterCount() == 0
                && m.getReturnType() == byte.class);
        if (tagGetId != null) {
            tagGetId.setAccessible(true);
        }
    }

    /** Базовый тег: супертип CompoundTag из NBT-пакета (Tag / ITag / NBTBase). */
    private Class<?> discoverBaseTagClass(Class<?> compound) {
        List<Class<?>> candidates = new ArrayList<>();
        candidates.addAll(java.util.Arrays.asList(compound.getInterfaces()));
        for (Class<?> c = compound.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            candidates.add(c);
        }
        // Сначала интерфейсы/суперклассы из .nbt пакета, которые являются супертипами compound
        for (Class<?> c : candidates) {
            if (inNbtPackage(c) && c != compound && c.isAssignableFrom(compound)
                    && c.getSimpleName().toLowerCase(Locale.ROOT).matches(".*(tag|nbtbase)")) {
                return c;
            }
        }
        // Затем: возвращаемый тип универсального геттера get(String)
        for (Method method : compound.getMethods()) {
            if (method.getParameterCount() == 1 && method.getParameterTypes()[0] == String.class
                    && isGenericTagType(method.getReturnType())) {
                return method.getReturnType();
            }
        }
        return null;
    }

    private Class<?> discoverListClass(Class<?> compound, String nbtPackage, Class<?> baseTag) {
        for (String name : new String[]{"ListTag", "NBTTagList"}) {
            try {
                return Class.forName(nbtPackage + "." + name);
            } catch (ClassNotFoundException ignored) {
                // Следующее имя
            }
        }
        for (Method method : compound.getMethods()) {
            Class<?> ret = method.getReturnType();
            if (method.getParameterCount() == 2
                    && method.getParameterTypes()[0] == String.class
                    && method.getParameterTypes()[1] == int.class
                    && inNbtPackage(ret) && ret != compound && baseTag.isAssignableFrom(ret)) {
                return ret;
            }
        }
        for (Field field : compound.getDeclaredFields()) {
            Class<?> type = field.getType();
            if (inNbtPackage(type) && type != compound && baseTag.isAssignableFrom(type)) {
                return type;
            }
        }
        return null;
    }

    private boolean isGenericTagType(Class<?> type) {
        return type != null
                && type != Object.class
                && type != String.class
                && inNbtPackage(type)
                && type != compoundClass
                && type != listClass
                && type.isAssignableFrom(compoundClass);
    }

    private static boolean inNbtPackage(Class<?> type) {
        if (type == null) {
            return false;
        }
        Package pkg = type.getPackage();
        String name = pkg == null ? "" : pkg.getName();
        return name.contains(".nbt") || name.endsWith("nbt") || name.equals("nbt");
    }

    private static Field[] allFields(Class<?> clazz) {
        List<Field> result = new ArrayList<>();
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            result.addAll(java.util.Arrays.asList(c.getDeclaredFields()));
        }
        return result.toArray(new Field[0]);
    }

    public Object toNms(ItemStack item) {
        return invoke(asNmsCopy, null, item);
    }

    /**
     * Для CraftItemStack возвращает ЖИВОЙ NMS-объект из инвентаря (поле handle),
     * чтобы правки не терялись при копировании/пересборке ItemMeta на Mohist.
     */
    public Object getLiveNmsHandle(ItemStack item) {
        if (craftItemHandleField != null && craftItemStackClass.isInstance(item)) {
            Object handle = getField(craftItemHandleField, item);
            if (handle != null) {
                return handle;
            }
        }
        return toNms(item);
    }

    public ItemStack toBukkit(Object nmsItem) {
        if (asCraftMirror != null) {
            return (ItemStack) invoke(asCraftMirror, null, nmsItem);
        }
        return (ItemStack) invoke(asBukkitCopy, null, nmsItem);
    }

    public String describeTag(Object nmsItem) {
        Object tag = invokeGetTag(nmsItem);
        return tag == null ? "<tag=null>" : tag.toString();
    }

    public Object invokeGetTag(Object nmsItem) {
        if (itemTagField != null) {
            return getField(itemTagField, nmsItem);
        }
        return invoke(itemGetTag, nmsItem);
    }

    public void setTag(Object nmsItem, Object compound) {
        if (itemTagField != null) {
            setField(itemTagField, nmsItem, compound);
        } else {
            invoke(itemSetTag, nmsItem, compound);
        }
    }

    public Object getOrCreateCompound(Object nmsItem) {
        Object tag = invokeGetTag(nmsItem);
        if (tag == null) {
            tag = newCompound();
            setTag(nmsItem, tag);
        }
        return tag;
    }

    public Object newCompound() {
        return construct(compoundConstructor);
    }

    public Object newList() {
        return construct(listConstructor);
    }

    public Object getTag(Object compound, String key) {
        return invoke(compoundGetTag, compound, key);
    }

    public Object getCompound(Object compound, String key) {
        return invoke(compoundGetCompound, compound, key);
    }

    public Object getOrCreateCompound(Object compound, String key) {
        Object result = getTag(compound, key);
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

    /** Создаёт отдельный StringTag для добавления в ListTag (например, display.Lore). */
    public Object newStringTag(String value) {
        Object temp = newCompound();
        putString(temp, "v", value);
        return getTag(temp, "v");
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

    @SuppressWarnings("unchecked")
    public void listAdd(Object list, Object entry) {
        if (listEntriesField != null) {
            try {
                ((List<Object>) listEntriesField.get(list)).add(entry);
                if (listTypeField != null && tagGetId != null) {
                    Object id = tagGetId.invoke(entry);
                    if (id instanceof Number) {
                        listTypeField.setByte(list, ((Number) id).byteValue());
                    }
                }
                return;
            } catch (IllegalAccessException | InvocationTargetException ex) {
                // Переходим к резервному методу add
            }
        }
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

    private static boolean isObjectMethod(Method method) {
        return method.getDeclaringClass() == Object.class
                || method.getName().equals("hashCode")
                || method.getName().equals("toString")
                || method.getName().equals("equals")
                || method.getName().equals("getClass");
    }

    private static Method findMethod(String stage, Class<?> clazz, Predicate<Method> predicate)
            throws NoSuchMethodException {
        Method found = findOptionalMethod(clazz, predicate);
        if (found == null) {
            throw new NoSuchMethodException("Этап '" + stage + "': подходящий метод не найден в " + clazz.getName());
        }
        return found;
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

    private static Object getField(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Ошибка чтения поля " + field.getName(), ex);
        }
    }

    private static void setField(Field field, Object target, Object value) {
        try {
            field.set(target, value);
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("Ошибка записи поля " + field.getName(), ex);
        }
    }

    /** Отладочная информация о найденных методах (только для консоли). */
    public String describe() {
        return "CraftItemStack=" + (craftItemStackClass == null ? "null" : craftItemStackClass.getName())
                + ", getTag=" + (itemGetTag == null ? "null" : itemGetTag.getName())
                + ", setTag=" + (itemSetTag == null ? "null" : itemSetTag.getName())
                + ", tagField=" + (itemTagField == null ? "null" : itemTagField.getName())
                + ", compound=" + (compoundClass == null ? "null" : compoundClass.getName())
                + ", baseTag=" + (baseTagClass == null ? "null" : baseTagClass.getName())
                + ", list=" + (listClass == null ? "null" : listClass.getName())
                + ", get=" + (compoundGetTag == null ? "null" : compoundGetTag.getName())
                + ", put=" + (compoundPutTag == null ? "null" : compoundPutTag.getName())
                + ", putString=" + (compoundPutString == null ? "null" : compoundPutString.getName())
                + ", getList=" + (compoundGetListByType == null ? "null" : compoundGetListByType.getName())
                + ", mirror=" + (asCraftMirror == null ? "null" : asCraftMirror.getName())
                + ", listEntries=" + (listEntriesField == null ? "null" : listEntriesField.getName())
                + ", tagGetId=" + (tagGetId == null ? "null" : tagGetId.getName())
                + ", handleField=" + (craftItemHandleField == null ? "null" : craftItemHandleField.getName())
                + ", compoundFields=[" + tagFieldCandidates + "]";
    }
}
