package es.udc.gac.fastmpj.xxdev.smdev;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import es.udc.gac.fastmpj.xxdev.Request;
import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;

public abstract class SMRequest extends Request {

    private int tag;
    private int context;
    private int src;
    private int dest;
    private int count;
    private int offset;
    private Object buf;
    private AtomicInteger statusCount;
    private int numObjects = 0;
    private AtomicBoolean completed;
    private AtomicBoolean serialized;
    /* A message that did not fit in the receive: only the process that receives gets it (see SMRecvRequest.iwait) */
    private volatile XxDevException error;

    public SMRequest(int tag, int context, int src, int dest, int count, int offset, Object buf, int statusCount){
        super();
        this.tag = tag;
        this.context = context;
        this.src = src;
        this.dest = dest;
        this.count = count;
        this.offset = offset;
        this.buf = buf;
        this.statusCount = new AtomicInteger(statusCount);
        this.completed = new AtomicBoolean(false);
        this.serialized = new AtomicBoolean(false);
    }



    // A request of smdev cannot be cancelled
    @Override
    public boolean cancel(){
        return false;
    }

    @Override
    public void free(){
    }

    @Override
    public  Status itest(){
        if(!completed.get())
            return null;
        else{
            return iwait();
        }
    }

    @Override
    public  Status iwait(){
        SpinWait wait = new SpinWait();

        while(!completed.get())
            wait.pause();

            Status st = new Status (src,tag,this.statusCount.get());
            st.setNumObj(this.getNumObjects());
        return st;

    }

    public int getTag() {
        return tag;
    }

    public void setTag(int tag) {
        this.tag = tag;
    }

    public int getContext() {
        return context;
    }

    public void setContext(int context) {
        this.context = context;
    }

    public int getSrc() {
        return src;
    }

    public int getDest() {
        return dest;
    }

    public void setSrc(int src) {
        this.src = src;
    }

    public int getCount() {
        return count;
    }

    public void setError(XxDevException error) {
        this.error = error;
    }

    public XxDevException getError() {
        return error;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public int getOffset() {
        return offset;
    }

    public void setOffset(int offset) {
        this.offset = offset;
    }

    public Object getBuf() {
        return buf;
    }

    public void setBuf(Object buf) {
        this.buf = buf;
    }


    public boolean isCompleted() {
        return completed.get();
    }


    public void setCompleted(boolean completed) {
        this.completed.set(completed);
    }


    public boolean isSerialized() {
        return serialized.get();
    }


    public void setSerialized(boolean serialized) {
        this.serialized.set(serialized);
    }


    public int getStatusCount() {
        return statusCount.get();
    }


    public void setStatusCount(int statusCount) {
        this.statusCount.set(statusCount);
    }


    public int getNumObjects() {
        return numObjects;
    }


    public void setNumObjects(int numObjects) {
        this.numObjects = numObjects;
    }

}
