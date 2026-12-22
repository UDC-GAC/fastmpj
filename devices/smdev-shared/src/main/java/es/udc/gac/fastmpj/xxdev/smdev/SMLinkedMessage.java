package es.udc.gac.fastmpj.xxdev.smdev;


public class SMLinkedMessage extends SMMessage {
    private int prev = -1;
    private int next = -1;

    public SMLinkedMessage(int tag, int context, int src, SMRequest req, int next, int prev){
        super(tag,context,src,req);
        this.prev = prev;
        this.next = next;
    }

    //free Element
    public SMLinkedMessage(int prev, int next){
        super(-1,-1,-1,null);
        this.prev = prev;
        this.next = next;
    }

    public int getPrev() {
        return prev;
    }

    public void setPrev(int prev) {
        this.prev = prev;
    }

    public int getNext() {
        return next;
    }

    public void setNext(int next) {
        this.next = next;
    }
}
