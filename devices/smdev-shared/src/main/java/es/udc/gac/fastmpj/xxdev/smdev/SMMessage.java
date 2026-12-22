package es.udc.gac.fastmpj.xxdev.smdev;

import es.udc.gac.fastmpj.xxdev.Device;

public class SMMessage {

    private int tag;
    private int context;
    private int src; // The source is always stored; the destination is the process that holds the message

    SMRequest req;

    private long counter;

    public SMMessage(int tag, int context, int src, SMRequest req){
        this.tag = tag;
        this.context = context;
        this.src = src;
        this.req = req;
        this.counter = -1;
    }



    public void setMessage(int tag, int context, int src, SMRequest req){
        this.tag = tag;
        this.context = context;
        this.src = src;
        this.req = req;
    }


    public boolean compare(int src, int tag, int context) {

        if ((this.src != src)&&(src!=Device.ANY_SOURCE)&&(this.src!=Device.ANY_SOURCE))
            return false;
        if ((this.tag !=tag)&&(tag!=Device.ANY_TAG)&&(this.tag!=Device.ANY_TAG))
            return false;
        if (this.context != context)
            return false;
        return true;
    }

    @Override
    public boolean equals(Object o){// Needed by the LinkedList
        SMMessage s = (SMMessage) o;
        return compare(s.getSrc(), s.getTag(), s.getContext());
    }

    @Override
    public int hashCode(){
        return 97*(src+tag+context);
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

    public void setSrc(int src) {
        this.src = src;
    }

    public SMRequest getReq() {
        return req;
    }

    public void setReq(SMRequest req) {
        this.req = req;
    }

    public long getCounter(){
        return this.counter;
    }

    public void setCounter(long counter){
        this.counter = counter;
    }
}
