#ifndef _MXMDEV_CONST_H
#define _MXMDEV_CONST_H

#include <mxm/api/mxm_api.h>

#if MXM_API < MXM_VERSION(2,0)
#include <mxm/api/mxm_addr.h>
#endif

#include "es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.h"

//#define DEBUG		/* Basic init and finalize info */
//#define DEBUG2	/* More detailed info in previous methods */
//#define DEBUG3	/* Point-to-point communication info */
//#define DEBUG4	/* Barrier info */
//#define DEBUG5	/* TCP connection data info */
//#define DEBUG6	/* Shows MXM configuration */
//#define DEBUG_REQ

#define MXM_VERSION(major, minor) (((major)<<MXM_MAJOR_BIT)|((minor)<<MXM_MINOR_BIT))

// After a little benchmarking MXMDEV_WAIT_1 seems the best option
#define MXMDEV_WAIT_1		//mxm_wait with progress
//#define MXMDEV_WAIT_2		//mxm_wait
//#define MXMDEV_WAIT_3		//mxm_req_wait
//#define MXMDEV_WAIT_4		//mxm_req_test with progress
//#define MXMDEV_WAIT_5		//mxm_req_test	HANGS!! (at least with MXM 1.5)

/* MXM connection timeout value in miliseconds. A negative value means infinity */
#define MXMDEV_CONNECTION_TIMEOUT	-1

#define MXMDEV_EP_ADDR_LEN		256

#define MXMDEV_TAG_BARRIER		65535
#define MXMDEV_CONTEXT_BARRIER		65535

#define MXMDEV_MQ_CONTEXT		25555 /* typedef uint16_t mxm_ctxid_t; */

#define MXMDEV_TCP_PORT			34999
#define MXMDEV_SLEEP_200MS		200000  /* For usleep C function: 200000 us = 200 ms */

#define MXMDEV_SEND_REQUEST_LIST	2000
#define MXMDEV_RECV_REQUEST_LIST	2000

typedef enum {
    MXMDEV_BLOCKING_SEND,     
    MXMDEV_NONBLOCKING_SEND, 
    MXMDEV_BLOCKING_SSEND,    
    MXMDEV_NONBLOCKING_SSEND,
} mxmdev_send_mode_t;

typedef enum {
    MXMDEV_BLOCKING_RECV,     
    MXMDEV_NONBLOCKING_RECV, 
} mxmdev_recv_mode_t;

typedef struct
{
	uint32_t rankSrc;
	uint32_t tag;
	uint32_t context;
	size_t   length;
} mxmdev_mq_status_t;

#if MXM_API < MXM_VERSION(2,0)
typedef struct
{
	int rank;               				/* Proccess Rank */
	struct sockaddr_storage ptl_addr[MXM_PTL_LAST];		/* Endpoint addresses */
} mxmdev_connection_data;
#else
typedef unsigned char byte;

typedef struct
{
	int rank;               		/* Proccess Rank */
	byte ep_addr[MXMDEV_EP_ADDR_LEN];	/* Endpoint address */
} mxmdev_connection_data;
#endif

void mxm_make_progress();

/*
	CONTEXT (16 bits) | TAG (16 bits) 
*/
#define MXMDEV_TAG_MASK			0xFFFFFFFFU
#define MXMDEV_ANY_TAG_MASK		0xFFFF0000U

#define MXMDEV_MQ_TAG_NONE		0x00000000U
#define MXMDEV_MQ_TAG_SHIFT_BITS	16
#define MXMDEV_MQ_TAG_MASK		0x0000FFFFU
#define MXMDEV_MQ_CONTEXT_MASK		0xFFFF0000U

#define MXMDEV_SET_MQ_TAG(mq_tag, tag, context)		\
{							\
        mq_tag = context;				\
        mq_tag = mq_tag << MXMDEV_MQ_TAG_SHIFT_BITS;	\
        mq_tag = mq_tag | (tag & MXMDEV_MQ_TAG_MASK);	\
}

/* get the tag from the bits */ 
#define MXMDEV_GET_TAG(mq_tag, tag)      		\
{                                              		\
	tag = (int) (mq_tag & MXMDEV_MQ_TAG_MASK);	\
}

/* get the context from the bits */ 
#define MXMDEV_GET_CONTEXT(mq_tag, context)							\
{                                                						\
	context = (int) ((mq_tag & MXMDEV_MQ_CONTEXT_MASK) >> MXMDEV_MQ_TAG_SHIFT_BITS);	\
}

#endif
