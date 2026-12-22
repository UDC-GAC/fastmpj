package mpi;

abstract class BasicDatatype extends Datatype
{
    BasicDatatype()
    {
        this.setSize(1);
        this.setLb(0);
        this.setUb(1);
        this.setExtent(this.getUb()-this.getLb());
    }
}
