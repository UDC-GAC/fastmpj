package es.udc.gac.fastmpj.xxdev.niodev;

import java.util.Objects;

class NIOSendRequest extends NIORequest
{
    NIOSendRequest(int rankDst, int tag, int context)
    {
        this.setRankDst(rankDst);
        this.setTag(tag);
        this.setContext(context);
    }

    NIOSendRequest(int rankSrc, int rankDst, int tag, int context, Object buffer, int offset, int count, int datatype, int dataSize)
    {
        super(rankSrc, rankDst, tag, context, buffer, offset, count, datatype, dataSize);
    }

    @Override
    public boolean equals(Object object)
    {
        NIOSendRequest sendRequest = null;

        /* If the object is not a NIOSendRequest then it returns false */
        if(!(object instanceof NIOSendRequest)) return false;

        sendRequest = (NIOSendRequest) object;

        if(this.getRankDst() != sendRequest.getRankDst()) return false;
        if(this.getTag() != sendRequest.getTag()) return false;
        if(this.getContext() != sendRequest.getContext()) return false;

        return true;
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(getRankDst(), getTag(), getContext());
    }
}
