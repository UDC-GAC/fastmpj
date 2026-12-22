package mpi;

class Prequest_Send extends Prequest
{
    private int dest;

    Prequest_Send(Object buf,int offset,int count,Datatype datatype,int dest,int tag,Comm comm)
    {
        super(buf,offset,count,datatype,tag,comm);
        this.dest = dest;
    }

    @Override
    public void Start() throws MPIException
    {
        Request req = this.getComm().Isend(this.getBuf(), this.getOffset(), this.getCount(), this.getDatatype(),
                this.dest, this.getTag());

        this.setActive(true);
        this.setRequest(req.getRequest());
        this.setStatus(req.getStatus());
    }
}
