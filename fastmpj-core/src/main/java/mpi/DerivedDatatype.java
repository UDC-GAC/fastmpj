package mpi;

abstract class DerivedDatatype extends Datatype
{
    private Datatype baseType;

    DerivedDatatype(Datatype baseType)
    {
        this.baseType = baseType;
    }

    @Override
    public void finalize() throws MPIException
    {
        this.setName(null);
        this.baseType = null;
    }

    Datatype getBaseType() {
        return baseType;
    }

    @Override
    Datatype getElementType()
    {
        return baseType.getElementType();
    }
}
