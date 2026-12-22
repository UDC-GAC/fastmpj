package es.udc.gac.fastmpj.xxdev;

/** A provider declared in src/test/resources/META-INF/services, for DeviceProviderTest. */
public final class TestDeviceProvider implements DeviceProvider
{
    static final String NAME = "testdev";

    @Override
    public String name()
    {
        return NAME;
    }

    @Override
    public Device create()
    {
        Device device = new Device()
        {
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
            public Request isend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
            {
                throw new UnsupportedOperationException();
            }

            @Override
            public void send(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
            {
                throw new UnsupportedOperationException();
            }

            @Override
            public Request issend(Object buf, int offset, int count, ProcessID destPID, int tag, int context)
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
            public Request irecv(Object buf, int offset, int count, ProcessID srcPID, int tag, int context, Status status)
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
        };

        device.setDeviceName(NAME);
        return device;
    }
}
