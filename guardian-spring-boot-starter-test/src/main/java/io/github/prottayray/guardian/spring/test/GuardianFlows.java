package io.github.prottayray.guardian.spring.test;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Gives a test the flows of these files. All flows are enforced.
 *
 * <p>The test does not start when a file is not valid.
 *
 * @see <a href="https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/flow-file.md">The flow file</a>
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface GuardianFlows {

    /** Where the files are, such as {@code flows/booking.json} on the classpath or {@code file:flows/booking.json}. */
    String[] value();
}
