package loader;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Method;

/** Счётчик выделенных байт текущего потока через ThreadMXBean (без жёсткой связи с API). */
public final class AllocMeter {
    private static final Object BEAN = findBean();
    private static final Method CURRENT = findMethod();

    private AllocMeter() {
    }

    public static long current() {
        if (BEAN == null || CURRENT == null) {
            return 0L;
        }
        try {
            Object value = CURRENT.getParameterTypes().length == 0
                    ? CURRENT.invoke(BEAN)
                    : CURRENT.invoke(BEAN, Long.valueOf(Thread.currentThread().getId()));
            return value instanceof Number ? ((Number) value).longValue() : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    public static boolean supported() {
        return BEAN != null && CURRENT != null;
    }

    private static Object findBean() {
        try {
            return ManagementFactory.getThreadMXBean();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Берём метод из публичного интерфейса com.sun.management.ThreadMXBean,
     * а не из класса реализации: реализация живёт в неэкспортированном пакете
     * модуля jdk.management и прямой reflection-вызов был бы запрещён.
     */
    private static Method findMethod() {
        Class<?> type = findInterface(BEAN == null ? null : BEAN.getClass());
        if (type == null) {
            return null;
        }
        try {
            return type.getMethod("getCurrentThreadAllocatedBytes");
        } catch (Throwable ignored) {
            try {
                return type.getMethod("getCurrentThreadAllocatedBytes", long.class);
            } catch (Throwable t) {
                return null;
            }
        }
    }

    private static Class<?> findInterface(Class<?> type) {
        if (type == null) {
            return null;
        }
        Class<?>[] interfaces = type.getInterfaces();
        for (Class<?> candidate : interfaces) {
            if ("com.sun.management.ThreadMXBean".equals(candidate.getName())) {
                return candidate;
            }
            Class<?> nested = findInterface(candidate);
            if (nested != null) {
                return nested;
            }
        }
        return findInterface(type.getSuperclass());
    }
}
