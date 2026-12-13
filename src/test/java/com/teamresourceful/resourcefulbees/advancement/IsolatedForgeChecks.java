package com.teamresourceful.resourcefulbees.advancement;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;

/** Registry fixtures stay in their own Java 8 class loader instead of leaking into other tests. */
final class IsolatedForgeChecks implements AutoCloseable {
    private final URLClassLoader isolated;
    private final Class<?> checks;

    IsolatedForgeChecks(Class<?> checksClass) throws ClassNotFoundException {
        URLClassLoader testLoader = (URLClassLoader) checksClass.getClassLoader();
        isolated = new URLClassLoader(testLoader.getURLs(), null);
        checks = isolated.loadClass(checksClass.getName());
    }

    void run(String name) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(name).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Override public void close() throws IOException { isolated.close(); }
}
