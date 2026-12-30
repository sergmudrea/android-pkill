package de.robv.android.xposed;

public final class XposedHelpers {
    public static Class<?> findClassIfExists(String className, ClassLoader classLoader) { return null; }

    public static Object getObjectField(Object obj, String fieldName) { throw new UnsupportedOperationException(); }

    public static Object callMethod(Object obj, String methodName, Object... args) { throw new UnsupportedOperationException(); }

    public static XC_MethodHook.Unhook findAndHookMethod(String className, ClassLoader classLoader, String methodName, Object... parameterTypesAndCallback) {
        throw new UnsupportedOperationException();
    }
}
