package es.udc.gac.fastmpj.runtime.starter;

import java.lang.reflect.InvocationTargetException;

import es.udc.gac.fastmpj.runtime.FMPJRuntimeException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;

class FMPJMulticoreStarterTest
{
    @Test
    void theExceptionOfTheApplicationIsShownNotTheOnesThatWrapIt()
    {
        RuntimeException application = new IllegalStateException("boom");
        Throwable wrapped = new FMPJRuntimeException(new InvocationTargetException(application));

        assertSame(application, FMPJMulticoreStarter.shownException(wrapped));
    }

    @Test
    void anyOtherExceptionIsShownAsItIs()
    {
        Throwable plain = new IllegalStateException("boom");

        assertSame(plain, FMPJMulticoreStarter.shownException(plain));
    }

    @Test
    void aRuntimeExceptionWithAnotherCauseIsShownAsItIs()
    {
        Throwable wrapped = new FMPJRuntimeException(new IllegalArgumentException("cause"));

        assertSame(wrapped, FMPJMulticoreStarter.shownException(wrapped));
    }

    @Test
    void aRuntimeExceptionWithoutCauseIsShownAsItIs()
    {
        Throwable wrapped = new FMPJRuntimeException("no cause");

        assertSame(wrapped, FMPJMulticoreStarter.shownException(wrapped));
    }

    @Test
    void anInvocationWithoutTargetIsShownAsTheRuntimeException()
    {
        Throwable wrapped = new FMPJRuntimeException(new InvocationTargetException(null));

        assertSame(wrapped, FMPJMulticoreStarter.shownException(wrapped));
    }

    @Test
    void anInvocationThatIsNotWrappedByTheRuntimeIsShownAsItIs()
    {
        Throwable invocation = new InvocationTargetException(new IllegalStateException("boom"));

        assertSame(invocation, FMPJMulticoreStarter.shownException(invocation));
    }

    @Test
    void onlyTheWrapperOfFMPJIsUnwrapped()
    {
        Throwable other = new RuntimeException(new InvocationTargetException(new IllegalStateException("boom")));

        assertSame(other, FMPJMulticoreStarter.shownException(other));
    }

    @Test
    void onlyAnInvocationIsUnwrapped()
    {
        Throwable wrapped = new FMPJRuntimeException(new IllegalArgumentException("outer", new IllegalStateException("inner")));

        assertSame(wrapped, FMPJMulticoreStarter.shownException(wrapped));
    }
}
