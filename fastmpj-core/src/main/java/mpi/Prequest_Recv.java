package mpi;

class Prequest_Recv extends Prequest
{
    private int src;

    Prequest_Recv(Object buf,int offset,int count,Datatype datatype,int src,int tag,Comm comm)
    {
        super(buf,offset,count,datatype,tag,comm);
        this.src = src;
    }

    @Override
    public void Start() throws MPIException
    {
        Request req = this.getComm().Irecv(this.getBuf(), this.getOffset(), this.getCount(), this.getDatatype(), this.src, this.getTag());

        this.setActive(true);
        this.setRequest(req.getRequest());
        this.setStatus(req.getStatus());
        this.setCompletion(req.getCompletion());
    }
}
