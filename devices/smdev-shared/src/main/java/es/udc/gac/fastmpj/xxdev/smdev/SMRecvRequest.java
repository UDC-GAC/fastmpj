package es.udc.gac.fastmpj.xxdev.smdev;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.URLClassLoader;

import es.udc.gac.fastmpj.xxdev.SpinWait;
import es.udc.gac.fastmpj.xxdev.Status;
import es.udc.gac.fastmpj.xxdev.XxDevException;


public class SMRecvRequest extends SMRequest {
    private byte[] serializedBuf = null;

    @Override
    public  Status iwait(){
        SpinWait wait = new SpinWait();

        while(!isCompleted())
            wait.pause();

        synchronized(this){
            if(isSerialized()){
                int idThread = Integer.parseInt(Thread.currentThread().getName());
                if((idThread == this.getSrc())&&(idThread!=this.getDest())){// The sender is trying to deserialize
                    setCompleted(true);
                    setSerialized(true);
                    Status st = new Status(getSrc(),getTag(),getStatusCount());
                    st.setNumObj(this.getNumObjects());
                    return st;
                }
                try{

                    ByteArrayInputStream bin = new ByteArrayInputStream(serializedBuf);
                    MyObjectInputStream ois = new MyObjectInputStream(bin);

                    ois.setClassLoader((URLClassLoader)Thread.currentThread().getContextClassLoader());
                    Object obj;
                    for(int index=0;index<getCount();index++){
                        try{
                            obj = ois.readObject();
                            ((Object [])getBuf())[index+getOffset()] = obj;
                        }catch(EOFException eof){
                            int realCount = index;
                            int oldCount = getCount();
                            int oldStatusCount = getStatusCount();
                            int diff = oldCount-realCount;
                            int bytesPerObject = oldStatusCount/oldCount;
                            setCount(realCount);
                            setNumObjects(realCount);
                            setStatusCount(oldStatusCount-(bytesPerObject*diff));
                            break;
                        }
                    }

                    ois.close();
                    setSerialized(false);
                    setCompleted(true);
                }

                catch (IOException e) {
                    throw new XxDevException(e);
                }
                catch (ClassNotFoundException e) {
                    throw new XxDevException(e);
                }
                catch(ArrayStoreException e){// The sender is trying to deserialize
                    setCompleted(true);
                    setSerialized(true);
                    Status st = new Status(getSrc(),getTag(),getStatusCount());
                    st.setNumObj(this.getNumObjects());
                    return st;
                }
            }

        }

        if(getError() != null)
            throw getError();

        Status st = new Status(getSrc(),getTag(),getStatusCount());
        st.setNumObj(this.getNumObjects());

        return st;

    }

    public SMRecvRequest(int tag, int context, int src, int dest, int count, int offset, Object buf, int statusCount){
        super(tag,context,src,dest,count,offset,buf,statusCount);
    }

    public byte[] getSerializedBuf() {
        return serializedBuf;
    }

    public void setSerializedBuf(byte[] serializedBuf) {
        this.serializedBuf = serializedBuf;
    }

}
