package es.udc.gac.fastmpj.xxdev.niodev;

import java.nio.ByteBuffer;

import es.udc.gac.fastmpj.xxdev.Device;


class NIORecvRequest extends NIORequest
{
    private NIOSendRequest sendRequest;
    private ByteBuffer byteBuffer;
    private int messageType;
    private int indexReceiveMap;
    /* Only known before the receive for the messages that arrived without a posted receive: it is what a probe says */
    private int numObjects;

    NIORecvRequest(int rankSrc, int tag, int context)
    {
        super(rankSrc, tag, context);
        this.sendRequest = null;
        this.byteBuffer = null;
        this.messageType = NIODeviceUtil.UNDEFINED_MESSAGE;
        this.indexReceiveMap = -1;
    }

    NIORecvRequest(int rankSrc, int rankDst, int tag, int context, int dataSize, int messageType)
    {
        super(rankSrc, rankDst, tag, context, dataSize);
        this.messageType = messageType;
        this.sendRequest = null;
        this.byteBuffer = null;
        this.indexReceiveMap = -1;
    }

    NIORecvRequest(int rankSrc, int rankDst, int tag, int context, Object buffer, int offset, int count, int datatype, int datasize)
    {
        super(rankSrc, rankDst, tag, context, buffer, offset, count, datatype, datasize);
        this.messageType = NIODeviceUtil.EAGER_MESSAGE;
        this.sendRequest = null;
        this.byteBuffer = null;
        this.indexReceiveMap = -1;
    }

    @Override
    public boolean equals(Object object)
    {
        NIORecvRequest recvRequest = null;

        /* If the object is not a NIORecvRequest then it returns false */
        if(!(object instanceof NIORecvRequest)) return false;

        recvRequest = (NIORecvRequest) object;

        if( (recvRequest.getRankSrc() != Device.ANY_SOURCE) && (this.getRankSrc() != Device.ANY_SOURCE)
                && (this.getRankSrc() != recvRequest.getRankSrc())) return false;

        if( (recvRequest.getTag() != Device.ANY_TAG) && (this.getTag() != Device.ANY_TAG)
                && (this.getTag() != recvRequest.getTag())) return false;

        if(recvRequest.getContext() != this.getContext()) return false;

        return true;
    }

    NIOSendRequest getSendRequest()
    {
        return sendRequest;
    }

    void setSendRequest(NIOSendRequest sendRequest)
    {
        this.sendRequest = sendRequest;
    }

    int getMessageType()
    {
        return messageType;
    }

    void setMessageType(int messageType)
    {
        this.messageType = messageType;
    }

    ByteBuffer getByteBuffer()
    {
        return byteBuffer;
    }

    void setByteBuffer(ByteBuffer byteBuffer)
    {
        this.byteBuffer = byteBuffer;
    }

    int getIndexReceiveMap()
    {
        return indexReceiveMap;
    }

    void setIndexReceiveMap(int indexReceiveMap)
    {
        this.indexReceiveMap = indexReceiveMap;
    }

    int getNumObjects()
    {
        return numObjects;
    }

    void setNumObjects(int numObjects)
    {
        this.numObjects = numObjects;
    }

    /*
     * equals() is a matching rule with ANY_SOURCE and ANY_TAG wildcards, so it is not transitive and only a constant
     * hash code honours the contract. It is fine because these requests are only searched with List.indexOf.
     */
    @Override
    public int hashCode()
    {
        return 0;
    }
}
