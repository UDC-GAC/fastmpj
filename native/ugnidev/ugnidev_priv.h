
#ifndef _Included_ugnidev_priv_h
#define _Included_ugnidev_priv_h

#include <stdint.h>
#include <gni_pub.h>

/* Environment variables:

	UGNIDEV_EAGER_MAX_MSG_SIZE: Maximum message size that can be sent using an EAGER protocol (i.e., threshold for switching from the EAGER to the RENDEZVOUS protocol)

	UGNIDEV_FMA_SMSG_MAX_MSG_SIZE: Maximum message size that can be sent using FMA SMSG (i.e., threshold for switching from using FMA SMSG to RDMA)

	UGNIDEV_RDMA_GET_MAX_MSG_SIZE: Maximum message size that can be sent using an RDMA GET operation (i.e., threshold for switching from using RDMA GET to RDMA PUT)

	UGNIDEV_RDMA_THRESHOLD: Maximum message size that can be sent using FMA DM (i.e., threshold for switching from using FMA DM to BTE for RDMA-based data transfers)

	UGNIDEV_FMA_SMSG_CREDITS: Maximum number of messages that can be buffered in the FMA SMSG mailbox at one time

	UGNIDEV_FMA_SMSG_RETRANS_COUNT: Maximum FMA SMSG retransmit count

	UGNIDEV_EAGER_NUM_BUFS: Number of available buffers to be used for EAGER messages which are sent through RDMA (i.e., UGNIDEV_FMA_SMSG_MAX_MSG_SIZE < message size <= UGNIDEV_EAGER_MAX_MSG_SIZE)

	UGNIDEV_UNEXP_MSG_QUEUE_SIZE: Initial size of the unexpected message queue (in bytes)

	UGNIDEV_RCACHE: UGNIDEV has an internal memory registration cache (regcache) which can improve repetitive communication of long messages. By default, UGNIDEV uses the regcache, but it can be disabled 			with UGNIDEV_RCACHE=0.

	UGNIDEV_RCACHE_MAX_NUM_BUFS: Maximum number of buffers that can be cached. A zero value, which is the default setting, means autoselect and a negative value means no limit.

	UGNIDEV_MAX_MEM_REG: Maximum number of concurrent memory registrations a process can hold. A zero value, which is the default setting, means autoselect and a negative value means no limit.
*/

#define UGNIDEV_HOSTFILE_LINE_LENGTH		16
#define UGNIDEV_CQ_ERR_STR_LENGTH		256
#define UGNIDEV_CACHELINE_SIZE      		64
#define UGNIDEV_LOCAL_CQ_SIZE			8192		/* This is the default value used in Cray MPI */
#define UGNIDEV_REMOTE_CQ_SIZE			40960		/* This is the default value used in Cray MPI */

#define UGNIDEV_EAGER_THRESHOLD_VAR_NAME	"UGNIDEV_EAGER_MAX_MSG_SIZE"
#define UGNIDEV_EAGER_THRESHOLD			16384				/* Threshold for switching from the EAGER to the RENDEZVOUS protocol */
#define UGNIDEV_EAGER_THRESHOLD_MAX		131072				/* Maximum possible value for UGNIDEV_EAGER_THRESHOLD */

/* Shared pool of buffers to be used for EAGER messages > fma_smsg_max_msg_size */
#define UGNIDEV_EAGER_NUM_BUFS_VAR_NAME		"UGNIDEV_EAGER_NUM_BUFS"
#define UGNIDEV_EAGER_POOL_NUM_BUFS		32		/* Number of buffers in the EAGER pool */
#define UGNIDEV_EAGER_POOL_NUM_BUFS_MIN		8		/* Minimum possible value for UGNIDEV_EAGER_POOL_NUM_BUFS */
#define UGNIDEV_EAGER_POOL_NUM_BUFS_MAX		128		/* Maximum possible value for UGNIDEV_EAGER_POOL_NUM_BUFS */

/* Shared pool of buffers for unexpected EAGER messages <= fma_smsg_max_msg_size */
#define UGNIDEV_UNEXP_POOL_SIZE_VAR_NAME	"UGNIDEV_UNEXP_MSG_QUEUE_SIZE"
#define UGNIDEV_UNEXP_POOL_SIZE			2097152		/* 2 MB */
#define UGNIDEV_UNEXP_POOL_MIN_SIZE		1048576		/* 1 MB */
#define UGNIDEV_UNEXP_POOL_MAX_SIZE		16777216	/* 16 MB */

/* Initial size of the pending SMSG list */
#define UGNIDEV_SMSG_LIST_SIZE			2048


#define UGNIDEV_RCACHE_VAR_NAME			"UGNIDEV_RCACHE"

#define UGNIDEV_RCACHE_MAX_NUM_BUFS_VAR_NAME	"UGNIDEV_RCACHE_MAX_NUM_BUFS"
#define UGNIDEV_RCACHE_MAX_NUM_BUFS		0

#define UGNIDEV_MAX_MEM_REG_VAR_NAME		"UGNIDEV_MAX_MEM_REG"
#define UGNIDEV_MAX_MEM_REG			0

/*  Declaration of the boolean data-type exactly the same way C99 does */
#ifndef __bool_true_false_are_defined
	#ifdef _Bool
		#define bool _Bool
	#else
		#define bool char
	#endif
	#define true	1
	#define false	0
	#define __bool_true_false_are_defined 1
#endif


/* Return codes */
typedef enum ugnidev_error {
	UGNIDEV_ERR_FIRST = -1,
	UGNIDEV_OK = 0,
	UGNIDEV_OK_NOT_COMPLETED = 1,
	UGNIDEV_ERR_OUT_OF_RESOURCE = 2,
	UGNIDEV_ERR_OUT_OF_MEMORY = 3,
	UGNIDEV_ERR_INVALID_PARAM = 4,
	UGNIDEV_ERR_NOT_FOUND = 5,
	UGNIDEV_ERR_INTERNAL = 6,
	UGNIDEV_ERR_UNKNOWN = 7,
	UGNIDEV_ERR_GNI = 8,
	UGNIDEV_ERR_NOT_IMPLEMENTED = 9,
	UGNIDEV_ERR_LAST = 10
} ugnidev_error_t;

typedef enum ugnidev_msg_type {
	UGNIDEV_MSG_SELF_SEND,
	UGNIDEV_MSG_EAGER_FMA_SMSG,
	UGNIDEV_MSG_EAGER_GET_INIT,		// Init a GET operation
	UGNIDEV_MSG_EAGER_GET_END,		// Finish a GET operation
	UGNIDEV_MSG_EAGER_PUT_INIT,		// Init a PUT operation
	UGNIDEV_MSG_EAGER_PUT_CTS,		// Clear to send: in response for a PUT_INIT
	UGNIDEV_MSG_EAGER_PUT_RTR,		// Request to receive: in response for a GET_INIT when GET can not be used
	UGNIDEV_MSG_EAGER_PUT_END,		// Finish a PUT operation
	UGNIDEV_MSG_RNDZV_GET_INIT,
	UGNIDEV_MSG_RNDZV_GET_END,
	UGNIDEV_MSG_RNDZV_PUT_INIT,
	UGNIDEV_MSG_RNDZV_PUT_CTS,
	UGNIDEV_MSG_RNDZV_PUT_RTR,		
	UGNIDEV_MSG_RNDZV_PUT_END
} ugnidev_msg_type_t;

typedef struct ugnidev_nic
{
	uint32_t 		id;			/* GNI NIC device identifier */
	uint32_t 		addr;			/* GNI NIC address */
	uint32_t 		pe_addr;		/* PE address of the GNI NIC attached */
	uint32_t		rank;			/* Rank that uses this GNI NIC */
	gni_nic_device_t	gni_nic_dev;		/* GNI NIC device type */
	gni_nic_handle_t	gni_nic_handle;		/* GNI NIC handle */
	gni_cq_handle_t		gni_local_cq_handle;	/* GNI handle of the local CQ that is used by this NIC */
} ugnidev_nic_t;

typedef struct ugnidev_msg_buf
{
	void			*buf_addr;	/* Pointer to the buffer */
	size_t   		buf_len;	/* Buffer length (in bytes) */
	gni_mem_handle_t	mem_handle;	/* GNI memory handle for the buffer */
	bool 			registered;	/* Is the buffer registered? */
	bool 			cached;		/* Is the buffer in the registration cache? */
	bool 			from_pool;	/* Does the buffer comes from a buffer pool? */
	struct ugnidev_msg_buf	*next;
} ugnidev_msg_buf_t;


/********************************************************************
MESSAGE FORMAT    : | MSG_HEADER | USER_DATA |
MSG_HEADER FORMAT : | MSG_TYPE | PEER_RANK | MSG_TAG | MSG_LEN |
*********************************************************************/
typedef struct ugnidev_msg_header
{
	ugnidev_msg_type_t	type;		/* Message type */
	uint32_t		peer_rank;	/* Rank of the remote peer (source or destination) */
	uint32_t		tag;		/* Message tag */
	uint32_t		len;		/* Message length (in bytes) */
} ugnidev_msg_header_t;

#define MSG_HEADER_SIZE		sizeof(ugnidev_msg_header_t)

typedef struct ugnidev_ctrl_msg
{
	uint64_t		send_req;	/* Memory address of the send request */
	uint64_t		recv_req;	/* Memory address of the recv request */
	uint64_t        	buf_addr;	/* Memory address of the source/destination buffer */
	gni_mem_handle_t	mem_handle;	/* GNI memory handle for the buffer */
} ugnidev_ctrl_msg_t;

#define CTRL_MSG_SIZE		sizeof(ugnidev_ctrl_msg_t)

#endif

