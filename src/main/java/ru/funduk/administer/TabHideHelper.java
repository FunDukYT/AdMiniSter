package ru.funduk.administer;

import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.UUID;

/**
 * Дополнительная страховка для удаления игрока из списка таба (PlayerInfoRemovePacket)
 * на сборках, где hidePlayer не полностью убирает entry из таба.
 * Работает только через рефлексию и полностью отключается при любой несовместимости
 * (в т.ч. на Mohist с переименованными NMS-классами): базовое скрытие через
 * Player.hidePlayer(Plugin, Player) при этом продолжает работать.
 */
public final class TabHideHelper {

    private static final String[] VERSION_PACKAGES = {
            "org.bukkit.craftbukkit.v1_20_R1",
            "org.bukkit.craftbukkit.v1_20_R2",
            "org.bukkit.craftbukkit.v1_20_R3",
            "org.bukkit.craftbukkit.v1_20_R4"
    };

    private final boolean available;
    private Method getHandle;
    private Field connectionField;
    private Method sendMethod;
    private Constructor<?> removePacketCtor;

    public TabHideHelper() {
        boolean ok = false;
        try {
            Class<?> craftPlayer = null;
            for (String pkg : VERSION_PACKAGES) {
                try {
                    craftPlayer = Class.forName(pkg + ".entity.CraftPlayer");
                    break;
                } catch (ClassNotFoundException ignored) {
                    // Следующая версия
                }
            }
            if (craftPlayer != null) {
                getHandle = craftPlayer.getMethod("getHandle");
                getHandle.setAccessible(true);
                Class<?> serverPlayer = getHandle.getReturnType();

                Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket");
                removePacketCtor = packetClass.getDeclaredConstructor(java.util.List.class);
                removePacketCtor.setAccessible(true);

                for (Field field : serverPlayer.getFields()) {
                    if (!Modifier.isStatic(field.getModifiers())) {
                        Method send = findSend(field.getType(), packetClass);
                        if (send != null) {
                            connectionField = field;
                            sendMethod = send;
                            break;
                        }
                    }
                }
                ok = connectionField != null && sendMethod != null;
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        this.available = ok;
    }

    private static Method findSend(Class<?> connectionClass, Class<?> packetClass) {
        for (Method method : connectionClass.getMethods()) {
            if (method.getParameterCount() == 1
                    && method.getParameterTypes()[0].isAssignableFrom(packetClass)) {
                return method;
            }
        }
        return null;
    }

    public boolean isAvailable() {
        return available;
    }

    public void removeFromTab(Player observer, UUID hiddenUuid) {
        if (!available) {
            return;
        }
        try {
            Object serverPlayer = getHandle.invoke(observer);
            Object connection = connectionField.get(serverPlayer);
            Object packet = removePacketCtor.newInstance(Collections.singletonList(hiddenUuid));
            sendMethod.invoke(connection, packet);
        } catch (Throwable ignored) {
            // Страховка не сработала — hidePlayer уже скрыл игрока стандартным способом
        }
    }
}
