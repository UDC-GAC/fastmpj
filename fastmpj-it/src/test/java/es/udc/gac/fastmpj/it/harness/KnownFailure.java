package es.udc.gac.fastmpj.it.harness;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Marks a test that checks the right behavior of something that is known to be broken, and that
 * is planned to be fixed. While the problem exists the test is reported as aborted (skipped),
 * with the reason; as soon as it passes, the build fails to say that the annotation has to be
 * removed, so a fixed problem cannot go unnoticed.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD})
@ExtendWith(KnownFailureExtension.class)
public @interface KnownFailure
{
    /** What is wrong, for example "fmpjrun exits with 0 when a rank fails". */
    String value();
}
