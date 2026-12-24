#ifndef _IBVX_H
#define _IBVX_H

#include <stdint.h>

/* Wild Cards */
#define IBVX_ANY_RANK		65535	/* Wild card for receiving from any rank */
#define IBVX_ANY_TAG		65535	/* Wild card for receiving with any tag */
#define HEADER_FIELD_NUM	4

typedef uint16_t IBV_Header[HEADER_FIELD_NUM];

/* Where the data of a message go when a receive has no buffer (IBV_IrecvSink, IBV_TryRecvEager) */
typedef void (*ibv_sink_t)(void *arg,const void *data,uint32_t bytes);

typedef struct tIBVBuffer
{
	uint64_t id;		/* Buffer ID */
	uint8_t status;		/* FREE, POSTED or COMPLETED */
	uint32_t size;		/* Buffer size (bytes) */
	uint32_t pos;		/* Buffer position in the pool */
	uint32_t bytes;		/* Size (bytes) of the sent/received data */
	uint8_t control;	/* Buffer of the pool of control messages, not of the send pool */
	uint64_t arrival;	/* Reception pool: order of arrival of the message among all the sources, from 0 */
	struct tIBVBuffer *prev;	/* Reception pool: the previous message that has arrived from the same source (COMPLETED buffers only) */
	struct tIBVBuffer *next;	/* Reception pool: the next one */
	void *addr;		/* Pointer to the buffer */
	struct ibv_mr *mr;	/* Pointer to the Memory Region */
} IBV_Buffer;

typedef struct tRequest
{
	uint32_t id;		/* Request ID */
	uint8_t completed;	/* Request completed? */
	uint8_t type;		/* Request type */
	uint8_t protocol;	/* EAGER or RENDEZVOUS */
	void *buffer;		/* Pointer to the data buffer */
	uint32_t bytes;		/* Size (bytes) of the sent/received data; for a receive, what was stored in the buffer */
	uint32_t msg_bytes;	/* Receive: size (bytes) of the message that was sent, larger than bytes if it did not fit */
	int32_t objects;	/* Message of serialized objects: how many objects, -1 for any other message */
	uint16_t peer_rank;	/* Rank of the remote peer */
	IBV_Header header;	/* Message header */
	ibv_sink_t sink;	/* Receive: where the data of the message go instead of a buffer, NULL for the buffer */
	void *sink_arg;		/* Receive: the argument of sink */
	uint8_t owns_buffer;	/* Receive with a sink: buffer is memory of the pool of copies that the library took for a rendezvous, and gives back when it completes */
	IBV_Buffer ibv_buf;	/* IBV Buffer used */
	struct tRequest *next;
} IBV_Request;

/* IBVX Communication handle (opaque handle) */
typedef IBV_Request* ibv_request_t;

/* IBVX Non-blocking operation status */
typedef struct IBV_Status
{
	uint16_t rankSrc;	/* For receive operation: source rank */
	uint16_t tag;		/* Message tag */
	uint32_t bytes;		/* Size (bytes) of the sended/received data; for a receive, what was stored in the buffer */
	uint32_t msg_bytes;	/* For receive operation: size (bytes) of the message that was sent, larger than bytes if it was truncated */
	uint32_t objects;	/* For receive and probe: number of objects of a message sent with IBV_IsendObjects, 0 for any other message */
} ibv_status_t;

int IBV_Init(int *argc, char **argv);
int IBV_Finalize();
int IBV_Barrier();
uint16_t IBV_Rank();
/* Receive buffers that the process keeps for each of the other processes: fixed (IBVX_BUFFERS_RECV) or computed from IBVX_MEMORY_BUDGET. Valid after IBV_Init. */
int IBV_RecvBuffersPerPeer();
uint16_t IBV_Size();
int IBV_Isend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
int IBV_Issend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
/*
 * As IBV_Isend and IBV_Issend for a message whose data are the serialization of the given number of objects, which a probe or a receive gets in
 * ibv_status_t. Only these messages carry the number (four more bytes), the others are not any larger.
 */
int IBV_IsendObjects(void *buffer,uint32_t size,uint32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
int IBV_IssendObjects(void *buffer,uint32_t size,uint32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
int IBV_Irecv(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_request_t *request);
/*
 * A receive with a sink instead of a buffer: when the request completes (inside IBV_IrecvSink, IBV_Test or IBV_Wait) the library calls
 * sink(arg,data,bytes) once, with at most size bytes of the message, and the data are valid until sink returns. They are where they arrived: in the
 * buffer of the pool for an eager message, in memory of the pool of copies, registered by the library, for a rendezvous one, and in the buffer of the
 * sender for a message that the process sent to itself (the sink runs then in the call that posts the later of the two operations, which may be a
 * send). It lets the caller copy them where it needs them, with a single copy and without reserving memory before it knows that there is a message.
 * sink must not call the library. The status of the request is as for IBV_Irecv.
 */
int IBV_IrecvSink(uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_sink_t sink,void *arg,ibv_request_t *request);
/*
 * The fast path of a receive: if an eager message that matches (rankSrc and tag may be the wild cards) has already arrived from another process and
 * fits in size bytes, it is copied to buffer, status is filled and the call returns 1, without creating a request. Otherwise it returns 0 and takes
 * nothing, so the receive that the caller posts next (IBV_Irecv, IBV_IrecvSink) finds the message as if this call had not been made: that is what
 * happens with a rendezvous message, one that does not fit (its truncation is told when the receive completes) and a send from the same process,
 * which has the priority for a receive from any source. A synchronous message is acknowledged. It returns -1 on error.
 * With a sink the data are given to sink(sink_arg,data,bytes) as in IBV_IrecvSink (once, and only if the call returns 1) and buffer is not used, so
 * the caller can pass NULL and look for the memory that it needs only when there is a message.
 */
int IBV_TryRecvEager(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_sink_t sink,void *sink_arg,ibv_status_t *status);
int IBV_Send(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context);
int IBV_Ssend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context);
int IBV_Recv(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status);
int IBV_Wait(ibv_request_t *request,ibv_status_t *status);
int IBV_Test(ibv_request_t *request,ibv_status_t *status);
/*
 * A non-blocking operation uses the memory of the caller until it completes. A buffer of this pool can be given to it when the memory of the
 * caller may move before that: IBV_GetCopyBuffer returns registered memory of at least size bytes (NULL on failure), which is the caller's until
 * IBV_PutCopyBuffer. IBV_IsendCopies tells whether IBV_Isend copies the data before it returns, so that the buffer of the caller is free at once.
 */
void* IBV_GetCopyBuffer(uint32_t size);
void IBV_PutCopyBuffer(void *buffer);
int IBV_IsendCopies(uint32_t size,uint16_t rankDst);
/* The same for IBV_Issend: a small message of a synchronous send is copied too (it completes when the receiver has matched it, not before) */
int IBV_IssendCopies(uint32_t size,uint16_t rankDst);
/*
 * The memory of the caller may not be where it was: some of it may have been given back to the system, and may be taken again at the same address with other
 * memory behind. IBVX keeps the memory of the large messages registered in case it is used again (IBVX_RCACHE), and does not use after this call what it
 * registered before. The buffers of the operations under way have to stay where they are, as always. Any thread can call it, at any moment.
 */
void IBV_MemoryMayHaveMoved(void);
int IBV_Iprobe(uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status);
int IBV_Probe(uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status);

#endif /* _IBVX_H */
