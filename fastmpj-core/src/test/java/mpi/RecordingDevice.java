package mpi;

import java.util.ArrayList;
import java.util.List;

import es.udc.gac.fastmpj.xxdev.Device;
import es.udc.gac.fastmpj.xxdev.ProcessID;
import es.udc.gac.fastmpj.xxdev.Status;

/**
 * A device that moves no data and writes down the calls that a collective makes, in order, so that a test can check the schedule of its
 * messages: {@code send N}, {@code isend N}, {@code irecv N} and, when a request is waited for, {@code wait irecv N} or {@code wait isend N}.
 */
final class RecordingDevice extends Device
{
    final List<String> events = new ArrayList<>();

    /** The device copies the data of a non-blocking send of more than this many bytes: never by default, always with a negative value */
    int copiesAbove = Integer.MAX_VALUE;

    @Override
    public boolean copiesNonBlockingSend(int bytes)
    {
        return bytes > copiesAbove;
    }

    /** A blocking send of at most this many bytes completes without a matching receive: never by default */
    int eagerUpTo = -1;

    @Override
    public boolean sendCompletesBeforeReceive(int bytes)
    {
        return bytes <= eagerUpTo;
    }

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
            return iwait();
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
    public Status recv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context)
    {
        events.add("recv " + srcPID.getRank());
        return new Status(srcPID.getRank(), tag, count, 0);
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
