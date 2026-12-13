package tau.ui;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.parallel.ResourceLock;

/**
 * Marks a test class whose assertions rest on text measured to the pixel,
 * such as a layout that changes at exactly the width a table needs. Swing
 * measures text through state shared across threads, and {@link ReadsLook}
 * classes build and measure components off the event thread, so a
 * measurement taken while one of them runs can come out a few pixels wide.
 * Such a class holds the JVM's look exclusively, as a {@link ChangesLook}
 * class does: no reader runs alongside it. It reads the look and never
 * changes it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ResourceLock(ChangesLook.RESOURCE)
public @interface MeasuresText {
}
