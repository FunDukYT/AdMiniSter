package ru.funduk.administer.locate;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Временный перехватчик сообщений консоли сервера (Log4j2) без compile-зависимости
 * от log4j: позволяет выполнить ванильную команду /locate от имени консоли и
 * получить её ответ для GUI, не показывая его игроку в чате.
 */
public final class ConsoleCapture implements AutoCloseable {

    private static final String ANSI = "\u001B\\[[;\\d]*m";

    private final List<String> lines;
    private final Object rootLogger;
    private final Class<?> coreLoggerClass;
    private final Class<?> appenderClass;
    private final Object appender;

    private ConsoleCapture(Object rootLogger, Class<?> coreLoggerClass,
                           Class<?> appenderClass, Object appender, List<String> lines) {
        this.rootLogger = rootLogger;
        this.coreLoggerClass = coreLoggerClass;
        this.appenderClass = appenderClass;
        this.appender = appender;
        this.lines = lines;
    }

    public static ConsoleCapture start() throws Exception {
        Class<?> appenderClass = Class.forName("org.apache.logging.log4j.core.Appender");
        Class<?> stateClass = Class.forName("org.apache.logging.log4j.core.LifeCycle$State");
        Class<?> coreLoggerClass = Class.forName("org.apache.logging.log4j.core.Logger");
        Object rootLogger = Class.forName("org.apache.logging.log4j.LogManager")
                .getMethod("getRootLogger").invoke(null);

        List<String> lines = Collections.synchronizedList(new ArrayList<>());
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("append")) {
                if (args != null && args.length > 0 && args[0] != null) {
                    try {
                        Object event = args[0];
                        Object message = event.getClass().getMethod("getMessage").invoke(event);
                        if (message != null) {
                            Object formatted = message.getClass().getMethod("getFormattedMessage").invoke(message);
                            if (formatted != null) {
                                lines.add(formatted.toString().replaceAll(ANSI, ""));
                            }
                        }
                    } catch (Throwable ignored) {
                        // Ненормативный LogEvent — пропускаем
                    }
                }
                return null;
            }
            if (name.equals("getName")) {
                return "AdMiniSterCapture";
            }
            if (name.equals("isStarted") || name.equals("ignoreExceptions")) {
                return true;
            }
            if (name.equals("getState")) {
                return Enum.valueOf((Class<Enum>) stateClass, "STARTED");
            }
            if (name.equals("start") || name.equals("stop")) {
                return null;
            }
            return defaultValue(method.getReturnType());
        };
        Object appender = Proxy.newProxyInstance(ConsoleCapture.class.getClassLoader(),
                new Class<?>[]{appenderClass}, handler);
        coreLoggerClass.getMethod("addAppender", appenderClass).invoke(rootLogger, appender);
        return new ConsoleCapture(rootLogger, coreLoggerClass, appenderClass, appender, lines);
    }

    public List<String> lines() {
        return lines;
    }

    @Override
    public void close() {
        try {
            coreLoggerClass.getMethod("removeAppender", appenderClass).invoke(rootLogger, appender);
        } catch (Throwable ignored) {
            // Логгер уже недоступен
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0D;
        }
        if (type == float.class) {
            return 0F;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
