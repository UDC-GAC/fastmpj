package es.udc.gac.fastmpj.xxdev.ugnidev;

import es.udc.gac.fastmpj.xxdev.Status;

class UGNISendRequest extends UGNIRequest
{
    public UGNISendRequest()
    {
        super();
    }

    public UGNISendRequest(int rankSrc,int tag)
    {
        super();
        this.status.setSource(UGNIDevice.getPids()[rankSrc]);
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
            if(UGNIDevice.hasObjectReceives())
            {
                while(nativeItest(this.handle) == 0)
                {
                    UGNIDevice.progressObjectReceives();
                    Thread.onSpinWait();
                }
            }
            else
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
        UGNIDevice.progressObjectReceives();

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
            return this.status;
        }
        return null;
    }

    private native void nativeIwait(long handle);
    private native int nativeItest(long handle);
}
