package tau.ui;

import java.awt.EventQueue;
import java.lang.reflect.InvocationTargetException;
import java.util.function.Supplier;

import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

/**
 * Runs a test's Swing work on the event thread. Swing keeps the styles of its
 * HTML labels in one place for the whole JVM, unguarded, so HTML built on a
 * test's own thread changes the widths another class is measuring. A test
 * wears {@link OnEventThread}; one that waits for work the event thread does
 * builds its components through {@link #get} instead.
 */
public final class EventThread implements InvocationInterceptor {

	private interface Work<T> {
		T run() throws Throwable;
	}

	/** What {@code work} gives, run on the event thread. */
	public static <T> T get(Supplier<T> work) {
		try {
			return call(work::get);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable e) {
			throw new IllegalStateException("The event thread did not finish the work", e);
		}
	}

	/** Runs {@code work} on the event thread, throwing here what it throws there. */
	private static <T> T call(Work<T> work) throws Throwable {
		if (EventQueue.isDispatchThread()) return work.run();
		Object[] result = new Object[1];
		Throwable[] thrown = new Throwable[1];
		try {
			EventQueue.invokeAndWait(() -> {
				try {
					result[0] = work.run();
				} catch (Throwable t) {
					thrown[0] = t;
				}
			});
		} catch (InvocationTargetException e) {
			throw e.getCause();
		}
		if (thrown[0] != null) throw thrown[0];
		@SuppressWarnings("unchecked")
		T t = (T) result[0];
		return t;
	}

	@Override
	public <T> T interceptTestClassConstructor(Invocation<T> invocation,
			ReflectiveInvocationContext<java.lang.reflect.Constructor<T>> context, ExtensionContext extension) throws Throwable {
		return call(invocation::proceed);
	}

	@Override
	public void interceptBeforeEachMethod(Invocation<Void> invocation,
			ReflectiveInvocationContext<java.lang.reflect.Method> context, ExtensionContext extension) throws Throwable {
		call(invocation::proceed);
	}

	@Override
	public void interceptTestMethod(Invocation<Void> invocation,
			ReflectiveInvocationContext<java.lang.reflect.Method> context, ExtensionContext extension) throws Throwable {
		call(invocation::proceed);
	}

	@Override
	public void interceptTestTemplateMethod(Invocation<Void> invocation,
			ReflectiveInvocationContext<java.lang.reflect.Method> context, ExtensionContext extension) throws Throwable {
		call(invocation::proceed);
	}

	@Override
	public void interceptDynamicTest(Invocation<Void> invocation, DynamicTestInvocationContext context,
			ExtensionContext extension) throws Throwable {
		call(invocation::proceed);
	}

	@Override
	public void interceptAfterEachMethod(Invocation<Void> invocation,
			ReflectiveInvocationContext<java.lang.reflect.Method> context, ExtensionContext extension) throws Throwable {
		call(invocation::proceed);
	}
}
