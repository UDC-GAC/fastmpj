package es.udc.gac.fastmpj.xxdev;

/** A message that is longer than the receive that matches it (MPI_ERR_TRUNCATE): the error belongs to the receiver and the device keeps working. */
public class XxDevTruncateException extends XxDevException
{
    private static final long serialVersionUID = 1L;

    public XxDevTruncateException(String msg)
    {
        super(msg);
    }
}
