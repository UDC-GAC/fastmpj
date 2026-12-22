package es.udc.gac.fastmpj.xxdev;

public class Status
{
    private ProcessID source;
    private int rank;
    private int tag;
    private int bytes;
    private int numObj;	//For serialized objects

    public Status()
    {
        this.rank = Device.ANY_SOURCE;
        this.source = new ProcessID(this.rank);
        this.tag = Device.ANY_TAG;
        this.bytes = 0;
        this.numObj = 0;
    }

    public Status(int rank, int tag, int bytes)
    {
        this.source = new ProcessID(rank);
        this.rank = rank;
        this.tag = tag;
        this.bytes = bytes;
        this.numObj = 0;
    }

    public Status(int rank, int tag, int bytes, int numObj)
    {
        this.source = new ProcessID(rank);
        this.rank = rank;
        this.tag = tag;
        this.bytes = bytes;
        this.numObj = numObj;
    }

    public int getBytes() {
        return bytes;
    }

    public void setBytes(int bytes) {
        this.bytes = bytes;
    }

    public ProcessID getSource() {
        return source;
    }

    public void setSource(ProcessID source) {
        this.source = source;
        this.rank = source.getRank();
    }

    public int getTag() {
        return tag;
    }

    public void setTag(int tag) {
        this.tag = tag;
    }

    public int getRank()
    {
        return this.rank;
    }

    public int getNumObj() {
        return numObj;
    }

    public void setNumObj(int numObj) {
        this.numObj = numObj;
    }
}
