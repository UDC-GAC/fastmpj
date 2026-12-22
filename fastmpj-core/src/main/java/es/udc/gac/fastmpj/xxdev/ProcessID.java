package es.udc.gac.fastmpj.xxdev;

public class ProcessID
{
    private int rank;

    /**
     * Constructor to create an object of ProcessID
     * @param rank Rank of the process
     */
    public ProcessID(int rank)
    {
        this.rank = rank;
    }

    /**
     * Sets rank of this ProcessID object
     * @param rank Rank of the process
     */
    public void setRank(int rank)
    {
        this.rank = rank;
    }

    /**
     * Gets rank of this ProcessID object
     * @return int Rank of the process
     */
    public int getRank()
    {
        return this.rank;
    }

    @Override
    public String toString()
    {
        return Integer.toString(this.rank);
    }

    @Override
    public boolean equals (Object obj)
    {
        boolean boEquals = false;

        if (obj instanceof ProcessID)
        {
            if (this.rank == ((ProcessID) obj).rank)
                boEquals = true;
        }
        return boEquals;
    }

    @Override
    public int hashCode()
    {
        return this.rank;
    }
}
