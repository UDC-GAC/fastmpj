package es.udc.gac.fastmpj.xxdev.smdev;

public class SMSendRequest extends SMRequest {

    public SMSendRequest(int tag, int context, int src, int dest,int count, int offset, Object buf, int statusCount){
        super(tag,context,src,dest,count,offset,buf,statusCount);
    }


}
