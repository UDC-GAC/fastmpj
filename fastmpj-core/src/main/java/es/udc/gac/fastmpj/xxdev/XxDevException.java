package es.udc.gac.fastmpj.xxdev;

public class XxDevException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    public XxDevException()
    {
        super();
    }

    public XxDevException(String msg)
    {
        super(msg);
    }

    public XxDevException(Throwable cause)
    {
        super(cause);
    }

    public XxDevException(String s, Throwable cause)
    {
        super(s, cause);
    }
}
