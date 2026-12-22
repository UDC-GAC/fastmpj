package es.udc.gac.fastmpj.it;

import es.udc.gac.fastmpj.it.mpi.Check;
import es.udc.gac.fastmpj.it.mpi.CheckFailed;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What {@link Check} says when something is wrong: the message is all that a person has to find the problem in a job of many ranks. */
class CheckTest
{
    private static String message(Runnable check)
    {
        return assertThrows(CheckFailed.class, check::run).getMessage();
    }

    @Test
    void aConditionThatHoldsDoesNothing()
    {
        assertDoesNotThrow(() -> Check.that(true, "never shown"));
    }

    @Test
    void aConditionThatFailsSaysWhatWasChecked()
    {
        assertTrue(message(() -> Check.that(false, "the status has the source of the message")).contains("the status has the source of the message"));
    }

    @Test
    void aFailureIsAnErrorNotAnException()
    {
        assertTrue(RuntimeException.class.isAssignableFrom(CheckFailed.class));
    }

    @Test
    void integersAreComparedAndTheMessageHasBoth()
    {
        assertDoesNotThrow(() -> Check.equal(5L, 5L, "count"));
        assertTrue(message(() -> Check.equal(5L, 6L, "count")).contains("count: expected <5> but was <6>"));
    }

    @Test
    void doublesAreComparedWithATolerance()
    {
        assertDoesNotThrow(() -> Check.equal(1.0, 1.0 + 1e-12, 1e-9, "sum"));

        String message = message(() -> Check.equal(1.0, 1.1, 1e-9, "sum"));

        assertTrue(message.contains("sum: expected <1.0> but was <1.1>"), message);
    }

    @Test
    void aNaNIsNeverEqualToANumberButItIsEqualToItself()
    {
        assertTrue(message(() -> Check.equal(1.0, Double.NaN, 1e-9, "x")).contains("NaN"));
        assertDoesNotThrow(() -> Check.equal(Double.NaN, Double.NaN, 1e-9, "x"));
    }

    @Test
    void arraysOfAnyTypeAreComparedByContent()
    {
        assertDoesNotThrow(() -> Check.equal(new int[] {1, 2, 3}, new int[] {1, 2, 3}, "ints"));
        assertDoesNotThrow(() -> Check.equal(new double[][] {{1, 2}, {3}}, new double[][] {{1, 2}, {3}}, "matrix"));
        assertDoesNotThrow(() -> Check.equal(new String[] {"a"}, new String[] {"a"}, "strings"));
    }

    @Test
    void anArrayThatDiffersShowsBothArraysAndTheFirstDifference()
    {
        String message = message(() -> Check.equal(new int[] {1, 2, 3}, new int[] {1, 9, 3}, "ints"));

        assertTrue(message.contains("ints"), message);
        assertTrue(message.contains("[1, 2, 3]") && message.contains("[1, 9, 3]"), message);
        assertTrue(message.contains("index 1"), message);
    }

    @Test
    void aBigArrayIsShownTruncatedWithItsLengthAndTheValuesWhereItDiffers()
    {
        byte[] expected = new byte[20_000_000], actual = new byte[20_000_000];

        actual[12_345_678] = 7;

        String message = message(() -> Check.equal(expected, actual, "payload"));

        assertTrue(message.length() < 800, "the message has " + message.length() + " characters");
        assertTrue(message.contains("20000000 elements"), message);
        assertTrue(message.contains("index 12345678") && message.contains("expected <0> but was <7>"), message);
    }

    @Test
    void arraysOfDifferentLengthAreAnError()
    {
        String message = message(() -> Check.equal(new int[] {1, 2}, new int[] {1, 2, 3}, "ints"));

        assertTrue(message.contains("length"), message);
    }

    @Test
    void anObjectThatIsNullIsNotEqualToOneThatIsNot()
    {
        assertDoesNotThrow(() -> Check.equal((Object) null, null, "o"));
        assertTrue(message(() -> Check.equal("a", null, "o")).contains("expected <a> but was <null>"));
    }

    @Test
    void theProcessCountIsCheckedAgainstTheAllowedOnes()
    {
        assertDoesNotThrow(() -> Check.requireProcesses(4, 4));
        assertDoesNotThrow(() -> Check.requireProcesses(2, 2, 4));
    }

    @Test
    void aWrongProcessCountIsAFailureThatSaysWhatIsNeededAndWhatThereIs()
    {
        assertTrue(message(() -> Check.requireProcesses(2, 4)).contains("needs exactly 4 processes, got 2"));
        assertTrue(message(() -> Check.requireProcesses(3, 2, 4)).contains("needs 2 or 4 processes, got 3"));
    }

    @Test
    void failAlwaysFailsWithItsMessage()
    {
        assertTrue(message(() -> Check.fail("the receive was never matched")).contains("the receive was never matched"));
    }

    @Test
    void withoutMpiTheRankIsUnknownAndTheMessageStillWorks()
    {
        assertEquals("x", message(() -> Check.that(false, "x")));
    }
}
