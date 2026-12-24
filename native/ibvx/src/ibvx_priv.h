#ifndef _IBVX_PRIV_H
#define _IBVX_PRIV_H

#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <stdint.h>
#include <errno.h>
#include <sys/types.h>
#include <sys/socket.h>
#include <netdb.h>
#include <infiniband/verbs.h>
#include "ibvx.h"

//#define DEBUG			//Basic init/finalize info
//#define DEBUG2		//Barrier methods info
//#define DEBUG3		//Pt2Pt Messaging info
//#define DEBUG4		//TCP and RDMA_CM info
//#define DEBUG5		//BufferPool info
//#define DEBUG6		//BufferCache info
//#define DEBUG7		//TCP connection setup info
//#define DEBUG8		//More TCP connection setup info
//#define DEBUG_CQ		//CQ related info
//#define DEBUG_SOCK		//Socket functions info
//#define DEBUG_REQ		//Request management info
//#define DEBUG_CONN_LOOP	//Init connection time info

#define IBVX_VERNO_MAJOR 1
#define IBVX_VERNO_MINOR 8

#define SLEEP_100MS			100000	/* For usleep C function: 100000 us = 100 ms */
#define SLEEP_20MS			20000	/* For usleep C function: 20000 us = 20 ms */
#define SLEEP_10MS			10000	/* For usleep C function: 10000 us = 10 ms */
#define CONNECT_RETRY_MIN_US		1000	/* Microseconds between two attempts to connect to a process that does not listen yet: an eighth of the */
#define CONNECT_RETRY_MAX_US		50000	/* time that has passed since the first one, between these two limits */
#define REQUEST_SEND			100	/* Request type for send messages with EAGER protocol using Send */
#define REQUEST_SEND_RDMA_WRITE		101	/* Request type for send messages with RENDEZVOUS protocol using RDMA_WRITE */
#define REQUEST_RECV			102	/* Request type for receive messages with EAGER/RENDEZVOUS protocols */
#define REQUEST_SEND_SYNC		103	/* Request type for synchronous send messages with EAGER protocol: they complete when the receiver acknowledges them */

/* MESSAGE TYPE HEADER FIELD OPTIONS */
/* Data Messages */
#define EAGER				110	/* Send with Eager protocol */
#define EAGER_SYNC			114	/* Send with Eager protocol that the receiver acknowledges when a receive matches it (synchronous mode) */
/* Control Messages */
#define RNDZV_START			111	/* Starts a send with Rendezvous protocol */
#define RNDZV_REPLY			112	/* Reply for a RNDZV_START message */
#define RNDZV_END			113	/* End for a send with Rendezvous protocol */
#define EAGER_ACK			115	/* Receiver -> sender: the EAGER_SYNC message with the given request id has been matched by a receive */

/* PROTOCOLS */
#define EAGER_PROTOCOL			120	/* Eager protocol */
#define RENDEZVOUS_PROTOCOL		121	/* Rendezvous protocol */
#define ANY_PROTOCOL			122	/* Wild card */

#define IBVX_TAG			65534
#define IBVX_CONTEXT			65534
#define IBVX_SELF_SEND			65534
#define IBVX_TCP_INIT_V1		1000	/* Removed: checkEnvironment warns and changes it to IBVX_TCP_INIT */
#define IBVX_TCP_INIT_V2		1001	/* Removed, too */
#define IBVX_TCP_INIT			1002
#define IBVX_RDMA_CM_INIT		2000
#define IBVX_INIT_DEFAULT		IBVX_TCP_INIT
#define IBVX_INIT_PORT_DEFAULT		30000
#define IBVX_PORT_DEFAULT		1
#define IBVX_PORT_GID_INDEX_DEFAULT	0
#define IBVX_PORT_MTU_DEFAULT		4096
#define IBVX_BUFFERS_SEND_DEFAULT	64	/* Number of buffers in send pool */
#define IBVX_BUFFERS_SEND_MIN		16
#define IBVX_BUFFERS_SEND_MAX		256
/*
 * Reception pool (one per peer): 0 buffers means that the number is computed from the memory budget of the process, between the minimum and
 * the maximum (see ComputeRecvBuffers). A fixed number may also be given, within the limits of a pool.
 */
#define IBVX_BUFFERS_RECV_AUTO		0
#define IBVX_BUFFERS_RECV_LIMIT_MIN	8
#define IBVX_BUFFERS_RECV_LIMIT_MAX	1024
#define IBVX_BUFFERS_RECV_MIN_DEFAULT	8
#define IBVX_BUFFERS_RECV_MAX_DEFAULT	128
/*
 * Pool of control messages: small registered buffers for the messages of the protocol (answers of the rendezvous, acknowledgements) and any other
 * message that fits, when the device cannot send them inline. 0 buffers: no pool.
 */
#define IBVX_BUFFERS_CONTROL_DEFAULT	512
#define IBVX_BUFFERS_CONTROL_MIN	16
#define IBVX_BUFFERS_CONTROL_MAX	65536
#define IBVX_CONTROL_SLOT_SIZE		64
#define IBVX_RCACHE_LIMIT_DEFAULT	0	/* MiB of the large messages that the cache may keep registered, 0 for no limit */
#define IBVX_RCACHE_LIMIT_MIN		0
#define IBVX_RCACHE_LIMIT_MAX		1048576
#define IBVX_MEMORY_BUDGET_DEFAULT	256	/* MiB of registered memory of a process for the send pool and the reception pools */
#define IBVX_MEMORY_BUDGET_MIN		1
#define IBVX_MEMORY_BUDGET_MAX		1048576
#define IBVX_CONNECT_TIMEOUT_DEFAULT	300	/* Seconds that a process waits in IBV_Init for another one to accept its TCP connection or, with RDMA_CM, for the connections with all the others */
#define IBVX_CONNECT_TIMEOUT_MIN	1
#define IBVX_CONNECT_TIMEOUT_MAX	86400
#define MAX_NOT_CONNECTED_PRINTED	8	/* With RDMA_CM, how many of the processes that did not connect are listed */
#define IBVX_RNDV_THRESHOLD_DEFAULT	32768	/* Default Rendezvous threshold value (in bytes) */
/*
 * Lowest possible Rendezvous threshold value (in bytes): the buffers of the pools are RNDV_THRESHOLD + HEADER_SIZE bytes, and the messages of the rendezvous
 * protocol travel in them; the reply, the largest, has RNDZV_REPLY_MSG_SIZE - HEADER_SIZE = 24 bytes of data (checked below). IBVDevice has the same limit.
 */
#define IBVX_RNDV_THRESHOLD_MIN		24
/* Highest possible Rendezvous threshold value (in bytes): the memory that the pools of buffers register grows with it. IBVDevice has the same limit. */
#define IBVX_RNDV_THRESHOLD_MAX		262144
#define IBVX_REQ_LIST_SIZE 		10000	/* Size of the initial available pre-allocated request list */
#define POLL_CQ_RATE			1	/* Number of CQ entries to poll from the CQ */
#define POLL_CQ_RATE_MAX		5	/* Maximum number of CQ entries to poll from the CQ */

#define MAX_HOSTNAME_LENGTH		100
#define MAX_ENV_VAR_LENGTH		50

/********************************************************************
MESSAGE FORMAT : | HEADER | PAYLOAD |
HEADER  FORMAT : | RANK_SRC | TAG | CONTEXT | MSG_TYPE |
*********************************************************************/
#define HEADER_FIELD_SIZE	sizeof(uint16_t)
#define HEADER_SIZE		(HEADER_FIELD_NUM*HEADER_FIELD_SIZE)

#define RNDZV_START_MSG_SIZE    (2*sizeof(uint32_t))+HEADER_SIZE
/* The type of a message that has data (EAGER, RNDZV_START) carries this bit when the data are serialized objects: the number of them follows the header (EAGER) or the size (RNDZV_START) */
#define IBVX_OBJECTS_FLAG	0x8000
#define IBVX_TYPE_MASK		0x7FFF
#define OBJECTS_FIELD_SIZE	sizeof(uint32_t)
/*
 * RNDZV_REPLY: id of the send, address, rkey, room of the receive, id of the receive. RNDZV_END: id of the receive, which the sender got in the reply, so that
 * the receive that waits for its end does not take the message of another one with the same source, tag and context.
 */
#define RNDZV_REPLY_MSG_SIZE    (4*sizeof(uint32_t))+sizeof(uint64_t)+HEADER_SIZE
#define RNDZV_END_MSG_SIZE      (sizeof(uint32_t)+HEADER_SIZE)
/* EAGER_SYNC: the id of the request of the sender follows the header (before the number of objects, if any); EAGER_ACK: that id */
#define EAGER_SYNC_FIELD_SIZE	sizeof(uint32_t)
#define EAGER_ACK_MSG_SIZE	(sizeof(uint32_t)+HEADER_SIZE)

/* Every message of the protocol has to fit in a buffer of the smallest possible threshold plus the header */
_Static_assert(IBVX_RNDV_THRESHOLD_MIN + HEADER_SIZE >= RNDZV_REPLY_MSG_SIZE, "IBVX_RNDV_THRESHOLD_MIN is too small for the reply of the rendezvous protocol");
_Static_assert(IBVX_RNDV_THRESHOLD_MIN + HEADER_SIZE >= RNDZV_START_MSG_SIZE + OBJECTS_FIELD_SIZE, "IBVX_RNDV_THRESHOLD_MIN is too small for the start of the rendezvous protocol");
_Static_assert(IBVX_RNDV_THRESHOLD_MIN + HEADER_SIZE >= RNDZV_END_MSG_SIZE, "IBVX_RNDV_THRESHOLD_MIN is too small for the end of the rendezvous protocol");
_Static_assert(IBVX_RNDV_THRESHOLD_MIN + HEADER_SIZE >= EAGER_ACK_MSG_SIZE, "IBVX_RNDV_THRESHOLD_MIN is too small for the acknowledgement of a synchronous eager send");
_Static_assert(IBVX_RNDV_THRESHOLD_MIN + HEADER_SIZE == RNDZV_REPLY_MSG_SIZE, "IBVX_RNDV_THRESHOLD_MIN should be the data of the largest message of the protocol, not more");

/*
	ibv_send_wr.wr_id:	uint64_t
	IBV_Buffer.pos:		uint32_t
	RANK_DST/RANK_SRC:	uint16_t

	POS (32 bits) | UNUSED (16 bits) | RANK_SRC/RANK_DST (16 bits)
*/
#define IBVBUFFER_RANK_SHIFT_BITS	32
#define IBVBUFFER_RANK_MASK		0x000000000000FFFFU
/* In the id of a send: the buffer is of the pool of control messages (one of the unused bits) */
#define IBVBUFFER_CONTROL_FLAG		0x0000000000010000U
#define IBVBUFFER_POS_MASK		0xFFFFFFFF00000000U

#define IBVBUFFER_SET_ID(id, pos, rank)			\
{							\
        id = pos;					\
	id = id << IBVBUFFER_RANK_SHIFT_BITS;		\
        id = id | (rank & IBVBUFFER_RANK_MASK);		\
}

/* The id of a send from a buffer of the send pool or of the pool of control messages */
#define IBVBUFFER_SET_SEND_ID(id, buf, rank)		\
{							\
	IBVBUFFER_SET_ID(id, (buf)->pos, rank)		\
	if((buf)->control)				\
		id |= IBVBUFFER_CONTROL_FLAG;		\
}

/* get the rank from the bits */ 
#define IBVBUFFER_GET_RANK(id, rank)      		\
{                                              			\
	rank = (uint16_t) (id & IBVBUFFER_RANK_MASK);	\
}

/* get the pos from the bits */ 
#define IBVBUFFER_GET_POS(id, pos)							\
{                                                					\
	pos = (uint32_t) ((id & IBVBUFFER_POS_MASK) >> IBVBUFFER_RANK_SHIFT_BITS);	\
}

typedef struct
{
  	struct rdma_cm_id *socket;	/* RDMA socket */
	uint16_t rank;			/* Process rank */
	int connected;			/* The connection is established */
	const char *last_error;		/* The last event that made this process try again, or NULL */
	int last_status;		/* Status of that event */
} IBV_RDMA_CM_Conn_Data;

typedef struct
{
	uint32_t qp_num;	/* QP number */
	uint16_t lid;           /* LID of the RDMA device port */
	union ibv_gid gid;	/* GID of the RDMA device port (added for RoCE support) */
	int gid_index;		/* GID index of the RDMA device port (added for RoCE support) */
	int mtu;		/* Active MTU of the RDMA device port */
	uint16_t rank;		/* Proccess rank */
} IBV_TCP_Conn_Data;

#endif /* _IBVX_PRIV_H */
