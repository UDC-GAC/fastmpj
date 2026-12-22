package es.udc.gac.fastmpj.it.apps;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;

/**
 * Calls one operation of the device layer ({@code es.udc.gac.fastmpj.xxdev.Device}) with arguments that no device may accept, and
 * with valid ones to see that they still work. The first argument is the operation: {@code send}, {@code ssend},
 * {@code isend}, {@code issend}, {@code recv} or {@code irecv}. Run it with two ranks.
 *
 * <p>Rank 0 prints one line {@code <operation> <case>: <outcome>} per invalid call, where the outcome is the
 * simple name of what the call threw, {@code accepted} if it returned, or {@code hung} if it did not return in
 * a few seconds; then it prints {@code <operation> valid: ok} after a valid exchange with rank 1 (that rank
 * sends or receives with another call, so the operation under test is the only one that varies). The rank ends
 * with exit code 4 if any invalid call was not rejected with {@code XxDevException}.
 */
public class DeviceArgs
{
    private static final int HUNG_AFTER_MILLIS = 3000;

    private static final int TAG_VALID = 100;

    public static void main(String[] args) throws Exception
    {
        String op = args[0];
        Device device = Device.getDevice();
        ProcessID[] ids = device.init(args);
        int rank = device.id().getRank();
        ProcessID peer = ids[1 - rank];
        boolean failed = false;

        if(rank == 0)
        {
            for(Map.Entry<String, Callable<Object>> badCall : badCalls(op, device, peer).entrySet())
            {
                String outcome = outcome(badCall.getValue());
                System.out.println(op + " " + badCall.getKey() + ": " + outcome);
                failed |= !outcome.equals(XxDevException.class.getSimpleName());
            }
            System.out.flush();
        }

        String[] valid = {"a", "b", "c"};
        boolean receives = op.equals("recv") || op.equals("irecv");

        if(rank == 0 && !receives)
        {
            call(op, device, valid, 1, 2, peer, TAG_VALID);
        }
        else if(rank == 1 && !receives)
        {
            String[] got = new String[3];
            device.recv(got, 1, 2, ids[0], TAG_VALID, TAG_VALID);
            check(got[1].equals("b") && got[2].equals("c"), "the receiver got " + java.util.Arrays.toString(got));
        }
        else if(rank == 1)
        {
            device.send(valid, 1, 2, ids[0], TAG_VALID, TAG_VALID);
        }
        else
        {
            String[] got = new String[3];
            call(op, device, got, 1, 2, peer, TAG_VALID);
            check(got[1].equals("b") && got[2].equals("c"), "the receiver got " + java.util.Arrays.toString(got));
        }

        if(rank == 0)
            System.out.println(op + " valid: ok");

        device.finish();

        if(failed)
            System.exit(4);
    }

    private static Map<String, Callable<Object>> badCalls(String op, Device device, ProcessID peer)
    {
        Map<String, Callable<Object>> calls = new LinkedHashMap<>();
        Object notAnArray = "not an array";
        Object[] objects = new String[3];
        int[] ints = new int[10];

        calls.put("notAnArray", () -> call(op, device, notAnArray, 0, 1, peer, 1));
        calls.put("notAnArrayWithTwo", () -> call(op, device, notAnArray, 0, 2, peer, 2));
        calls.put("objectsOverflowByCount", () -> call(op, device, objects, 1, 3, peer, 3));
        calls.put("objectsOverflowByLength", () -> call(op, device, objects, 0, 4, peer, 4));
        calls.put("objectsOffsetAtTheEnd", () -> call(op, device, objects, 3, 1, peer, 5));
        calls.put("primitivesOverflow", () -> call(op, device, ints, 5, 6, peer, 6));
        calls.put("negativeOffset", () -> call(op, device, ints, -1, 1, peer, 7));
        calls.put("negativeCount", () -> call(op, device, ints, 0, -1, peer, 8));
        calls.put("nullBuffer", () -> call(op, device, null, 0, 1, peer, 9));
        return calls;
    }

    /** Runs the call in a thread, so that a call that waits for a message that will never come is reported and not waited for. */
    private static String outcome(Callable<Object> call) throws InterruptedException
    {
        Object[] result = new Object[1];
        Thread thread = new Thread(() -> {
            try
            {
                call.call();
                result[0] = "accepted";
            }
            catch(Throwable t)
            {
                result[0] = t.getClass().getSimpleName();
            }
        }, "device-call");
        thread.setDaemon(true);
        thread.start();
        thread.join(HUNG_AFTER_MILLIS);
        return result[0] == null ? "hung" : (String) result[0];
    }

    private static Object call(String op, Device device, Object buf, int offset, int count, ProcessID peer, int tag) throws XxDevException
    {
        switch(op)
        {
            case "send":
                device.send(buf, offset, count, peer, tag, tag);
                return null;
            case "ssend":
                device.ssend(buf, offset, count, peer, tag, tag);
                return null;
            case "isend":
                return wait(device.isend(buf, offset, count, peer, tag, tag));
            case "issend":
                return wait(device.issend(buf, offset, count, peer, tag, tag));
            case "recv":
                return device.recv(buf, offset, count, peer, tag, tag);
            case "irecv":
                return wait(device.irecv(buf, offset, count, peer, tag, tag, new Status()));
            default:
                throw new IllegalArgumentException("unknown operation " + op);
        }
    }

    private static Status wait(Request request)
    {
        return request.iwait();
    }

    private static void check(boolean condition, String message)
    {
        if(!condition)
        {
            System.out.println("ERROR: " + message);
            System.exit(5);
        }
    }
}
