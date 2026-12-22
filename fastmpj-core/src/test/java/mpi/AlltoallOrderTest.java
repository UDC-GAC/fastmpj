package mpi;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The algorithm that Alltoall uses by default for small messages must not make the processes wait for one another step by step: a
 * process posts all its receives, then sends to all the others and only then waits. Posting the receives first keeps it free of deadlock
 * for any message size (a send that waits for its receive, as in the rendezvous protocol, always finds it posted); not waiting between the
 * sends keeps the time at about one latency instead of one latency per process. The device records the order of the calls.
 */
class AlltoallOrderTest
{
    private static final int SIZE = 4, ME = 1;

    private final List<String> events = new ArrayList<>();

    private final class RecordingRequest extends es.udc.gac.fastmpj.xxdev.Request
    {
        private final String name;

        RecordingRequest(String name)
        {
            this.name = name;
        }

        @Override
        public Status iwait()
        {
            events.add("wait " + name);
            return new Status(0, 0, 0, 0);
        }

        @Override
        public Status itest()
        {
            return null;
        }

        @Override
        public void free()
        {}

        @Override
        public boolean cancel()
        {
            return false;
        }
    }

    private final class RecordingDevice extends Device
    {
        @Override
        public void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            events.add("send " + destPID.getRank());
        }

        @Override
        public es.udc.gac.fastmpj.xxdev.Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            events.add("isend " + destPID.getRank());
            return new RecordingRequest("isend " + destPID.getRank());
        }

        @Override
        public es.udc.gac.fastmpj.xxdev.Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status)
        {
            events.add("irecv " + srcPID.getRank());
            return new RecordingRequest("irecv " + srcPID.getRank());
        }

        @Override
        public ProcessID[] init(String[] args)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public ProcessID id()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void finish()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public es.udc.gac.fastmpj.xxdev.Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void ssend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status probe(ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Status iprobe(ProcessID srcPID, int tag, int context)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getThreadLevelSupport()
        {
            throw new UnsupportedOperationException();
        }
    }

    private Intracomm communicator()
    {
        ProcessID[] pids = new ProcessID[SIZE];

        for(int i = 0; i < SIZE; i++)
            pids[i] = new ProcessID(i);

        return new Intracomm(new RecordingDevice(), new Group(pids, ME), 10);
    }

    @Test
    void allReceivesArePostedBeforeTheFirstSendAndNothingIsWaitedForBetweenTheSends() throws MPIException
    {
        byte[] send = {10, 11, 12, 13};
        byte[] recv = new byte[SIZE];

        communicator().Alltoall(send, 0, 1, MPI.BYTE, recv, 0, 1, MPI.BYTE);

        int others = SIZE - 1;
        int firstSend = -1, lastSend = -1, firstWait = Integer.MAX_VALUE, lastReceive = -1;

        for(int i = 0; i < events.size(); i++)
        {
            String e = events.get(i);

            if(e.startsWith("irecv"))
                lastReceive = i;
            else if(e.startsWith("send") || e.startsWith("isend"))
            {
                if(firstSend < 0)
                    firstSend = i;

                lastSend = i;
            }
            else if(e.startsWith("wait"))
                firstWait = Math.min(firstWait, i);
        }

        assertEquals(others, events.stream().filter(e -> e.startsWith("irecv")).count(), "one receive per other process: " + events);
        assertEquals(others, events.stream().filter(e -> e.startsWith("send") || e.startsWith("isend")).count(), "one send per other process: " + events);
        assertTrue(lastReceive < firstSend, "every receive is posted before the first send: " + events);
        assertTrue(lastSend < firstWait, "no wait between the sends: " + events);
        assertEquals(others, events.stream().filter(e -> e.startsWith("wait irecv")).count(), "every receive is waited for: " + events);

        for(int other = 0; other < SIZE; other++)
        {
            if(other == ME)
                continue;

            assertTrue(events.contains("irecv " + other), "receives from " + other + ": " + events);
            assertTrue(events.contains("send " + other) || events.contains("isend " + other), "sends to " + other + ": " + events);
        }

        // the block that stays in the process is copied by the algorithm itself; the rest is the device's job
        assertEquals(send[ME], recv[ME]);
    }
}
