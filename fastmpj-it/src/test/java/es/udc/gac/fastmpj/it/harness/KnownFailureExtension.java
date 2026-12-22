package es.udc.gac.fastmpj.it.harness;

import java.lang.reflect.Method;

import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.opentest4j.AssertionFailedError;
import org.opentest4j.TestAbortedException;

/** Implements {@link KnownFailure}. */
public class KnownFailureExtension implements InvocationInterceptor
{
    @Override
    public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext) throws Throwable
    {
        intercept(invocation, extensionContext);
    }

    /** Parameterized tests are not test methods for JUnit, but templates. */
    @Override
    public void interceptTestTemplateMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext extensionContext) throws Throwable
    {
        intercept(invocation, extensionContext);
    }

    private static void intercept(Invocation<Void> invocation, ExtensionContext extensionContext) throws Throwable
    {
        String reason = extensionContext.getRequiredTestMethod().getAnnotation(KnownFailure.class).value();

        try
        {
            invocation.proceed();
        }
        catch(AssertionError t)
        {
            // The check failed: this is the known problem. Any other error (of the test or of the harness) is a real one
            throw new TestAbortedException("Known failure (" + reason + "): " + firstLine(t), t);
        }

        throw new AssertionFailedError("The test passes now: remove @KnownFailure (\"" + reason + "\")");
    }

    private static String firstLine(Throwable t)
    {
        String message = String.valueOf(t.getMessage());
        int end = message.indexOf('\n');
        return t.getClass().getSimpleName() + ": " + (end < 0 ? message : message.substring(0, end));
    }
}
