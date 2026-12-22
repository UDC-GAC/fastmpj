#include "es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice.h"

/* PSM connection timeout value in nanoseconds */
#define PSMDEV_CONNECTION_TIMEOUT	0.5*1e9
#define PSMDEV_EP_CLOSE_TIMEOUT		5*1e9

#define PSMDEV_TAG_BARRIER		65535
#define PSMDEV_CONTEXT_BARRIER		65535

#define PSMDEV_TCP_PORT			34999
#define PSMDEV_SLEEP_200MS		200000  /* For usleep C function: 200000 us = 200 ms */

//#define DEBUG		/* Basic init and finalize info */
//#define DEBUG2	/* More detailed info in previous methods */
//#define DEBUG3	/* Point-to-point communication info */
//#define DEBUG4	/* Native Barrier info */
//#define DEBUG5	/* TCP connection data info */

typedef struct
{
        psm_epid_t peer_endpointID;	/* Endpoint ID */
	uint64_t peer_networkID;	/* Network ID */
        int rank;               	/* Proccess Rank */
} psm_connection_data;

/*
	CONTEXT (16 bits) | TAG (32 bits) | RANK (16 bits)
*/

#define PSMDEV_MQ_FLAGS_NONE		0x0000000000000000ULL
#define PSMDEV_MQ_TAGSEL_ALL		0xFFFFFFFFFFFFFFFFULL

#define PSMDEV_TAG_BITS			32
#define PSMDEV_SRC_RANK_BITS		16

#define PSMDEV_32_BITS_MASK		0x00000000FFFFFFFFULL
#define PSMDEV_16_BITS_MASK		0x000000000000FFFFULL

#define PSMDEV_TAG_MASK			0x0000FFFFFFFF0000ULL
#define PSMDEV_SRC_RANK_MASK		0x000000000000FFFFULL

#define PSMDEV_MQ_TAGSEL_ANY_SRC_RANK	0xFFFFFFFFFFFF0000ULL
#define PSMDEV_MQ_TAGSEL_ANY_TAG	0xFFFF00000000FFFFULL

/* get the rank from the bits */ 
#define PSMDEV_GET_SRC_RANK(mq_tag, src_rank)      		\
{                                               		\
	src_rank = (int) (mq_tag & PSMDEV_SRC_RANK_MASK);	\
}

/* get the tag from the bits */ 
#define PSMDEV_GET_TAG(mq_tag, tag)                 				\
{                                                				\
	tag = (int) ((mq_tag & PSMDEV_TAG_MASK) >> PSMDEV_SRC_RANK_BITS);	\
}

#define PSMDEV_SET_MQ_TAG(mq_stag, context, tag, rank)		\
{								\
        mq_stag = context;					\
        mq_stag = mq_stag << PSMDEV_TAG_BITS;			\
        mq_stag = mq_stag | (tag & PSMDEV_32_BITS_MASK);	\
        mq_stag = mq_stag << PSMDEV_SRC_RANK_BITS;		\
        mq_stag = mq_stag | (rank & PSMDEV_16_BITS_MASK);	\
}

