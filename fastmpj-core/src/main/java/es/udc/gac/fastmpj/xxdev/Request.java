package es.udc.gac.fastmpj.xxdev;

public abstract class Request
{
    protected Status status;

    protected Request()
    {
        this.status = new Status();
    }

    public abstract Status iwait();

    public abstract Status itest();

    public abstract void free();

    public abstract boolean cancel();

    public Status getStatus()
    {
        return this.status;
    }

    public void setStatus(Status status)
    {
        this.status = status;
    }
}
