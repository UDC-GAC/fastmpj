package mpi;

/** The ranks that {@link Cartcomm#Shift(int, int)} returns. */
public class ShiftParms
{
    /** Rank to receive from, or {@link MPI#PROC_NULL} if there is none. */
    public int rankSource;
    /** Rank to send to, or {@link MPI#PROC_NULL} if there is none. */
    public int rankDest;

    ShiftParms() {}

    int getRankSource() {
        return rankSource;
    }

    void setRankSource(int rankSource) {
        this.rankSource = rankSource;
    }

    int getRankDest() {
        return rankDest;
    }

    void setRankDest(int rankDest) {
        this.rankDest = rankDest;
    }
}
