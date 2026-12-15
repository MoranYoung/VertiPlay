package dev.vertiplay.shizuku;

import java.lang.reflect.Method;

/**
 * Вызов Method.invoke без создания нового массива аргументов
 * (Kotlin-spread копирует массив — в горячем пути это лишняя аллокация).
 */
public final class RawInvoker {
    private RawInvoker() {
    }

    public static Object call(Method m, Object target, Object[] args) throws Exception {
        return m.invoke(target, args);
    }
}
