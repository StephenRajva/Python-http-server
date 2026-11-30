package dev.stephenraj.http;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Zero-dependency test runner: runs every public static void test*() method in the listed classes. */
public final class TestRunner {
    public static void main(String[] args) throws Exception {
        Class<?>[] suites = {ParserTest.class, RouterTest.class, ServerIntegrationTest.class};
        int passed = 0;
        List<String> failures = new ArrayList<>();
        for (Class<?> suite : suites) {
            for (Method m : suite.getDeclaredMethods()) {
                if (!m.getName().startsWith("test") || !Modifier.isStatic(m.getModifiers())) continue;
                try {
                    m.invoke(null);
                    passed++;
                    System.out.println("PASS " + suite.getSimpleName() + "." + m.getName());
                } catch (java.lang.reflect.InvocationTargetException e) {
                    failures.add(suite.getSimpleName() + "." + m.getName() + ": " + e.getCause());
                    System.out.println("FAIL " + suite.getSimpleName() + "." + m.getName() + ": " + e.getCause());
                }
            }
        }
        System.out.printf("%n%d passed, %d failed%n", passed, failures.size());
        if (!failures.isEmpty()) System.exit(1);
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void equal(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    static void throwsStatus(int status, ThrowingRunnable r) {
        try {
            r.run();
        } catch (HttpException e) {
            equal(status, e.status());
            return;
        } catch (Exception e) {
            throw new AssertionError("expected HttpException " + status + " but got " + e);
        }
        throw new AssertionError("expected HttpException " + status);
    }

    @FunctionalInterface
    interface ThrowingRunnable { void run() throws Exception; }
}
