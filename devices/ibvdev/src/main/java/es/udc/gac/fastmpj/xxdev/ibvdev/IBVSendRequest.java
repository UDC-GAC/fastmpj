package es.udc.gac.fastmpj.xxdev.ibvdev;

import es.udc.gac.fastmpj.xxdev.Status;

class IBVSendRequest extends IBVRequest
{
    public IBVSendRequest()
    {
        super();
    }

    public IBVSendRequest(int rankSrc,int tag)
    {
        super();
        this.status.setSource(IBVDevice.getPids()[rankSrc]);
        this.status.setTag(tag);
    }

    @Override
    public Status iwait()
    {
        if(this.waitcalled == 0)
        {
            if(this.auxRequest != null)
                this.auxRequest.iwait();

            // A send of a message that needs the rendezvous protocol ends when the receiver posts the receive of its data, and a receive of
            // objects posts it when its process waits or tests for that receive: while this process waits for a send, the receives of
            // objects that it has posted have to go on, or two processes that wait for their sends first would wait for ever
            if(IBVDevice.hasObjectReceives())
                while(nativeItest(this.handle) == 0)
                {
                    IBVDevice.progressObjectReceives();
                    Thread.onSpinWait();
                }

            nativeIwait(this.handle);
            this.waitcalled = 1;
        }
        return this.status;
    }

    @Override
    public Status itest()
    {
        if(this.waitcalled == 1)
            return this.status;

        // As in iwait: a process that only tests for its sends has to let its receives of objects go on as well
        IBVDevice.progressObjectReceives();

        int isCompleted = 0;

        if(this.auxRequest != null)
        {
            if(this.auxRequest.itest() == null)
                return null;

            this.auxRequest.iwait();
        }

        isCompleted = nativeItest(this.handle);

        if(isCompleted == 1)
        {
            this.waitcalled = 1;
            nativeIwait(this.handle);
            return this.status;
        }
        return null;
    }

    private native void nativeIwait(long handle);
    private native int nativeItest(long handle);
}
