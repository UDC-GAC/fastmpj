package mpi;

/** The key of an attribute that is cached in a communicator. */
public class Keyval
{
    private static int keys = 0;
    private Integer key;

    private Keyval(Integer key)
    {
        this.key = key;
    }

    static synchronized Keyval createKey()
    {
        return new Keyval(Integer.valueOf(Keyval.keys++));
    }

    void free()
    {
        this.key = null;
    }

    boolean isValid()
    {
        return this.key != null;
    }

    @Override
    public String toString()
    {
        return this.key == null ? "(freed)" : this.key.toString();
    }
}
