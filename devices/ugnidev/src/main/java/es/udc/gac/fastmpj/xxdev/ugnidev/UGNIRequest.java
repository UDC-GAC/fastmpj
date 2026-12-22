package es.udc.gac.fastmpj.xxdev.ugnidev;

import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.Status;

abstract class UGNIRequest extends Request
{
    long handle;
    /** The native memory that the operation reads or writes while it is in flight (see the C code): 0 when there is none */
    long pending;
    int waitcalled;
    UGNIRequest auxRequest;

    public UGNIRequest()
    {
        super();
        this.handle = 0;
        this.pending = 0;
        this.waitcalled = 0;
        this.auxRequest = null;
    }

    @Override
    public boolean cancel()
    {
        return false;
    }

    @Override
    public abstract Status iwait();
    @Override
    public abstract Status itest();

    @Override
    public void free()
    {
    }

    void setAuxRequest(UGNIRequest auxRequest)
    {
        this.auxRequest = auxRequest;
    }
}
