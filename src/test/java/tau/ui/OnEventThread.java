package tau.ui;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Runs a test on the event thread or, worn by a class, all its tests with
 * their set-up and fields ({@link EventThread}). Not for a test that waits for
 * work the event thread does: it would hold up what it waits for.
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(EventThread.class)
public @interface OnEventThread {
}
