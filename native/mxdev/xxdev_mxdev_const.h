#include "myriexpress.h"

//#define DEBUG4

/* In milliseconds (DEFAULT 1 minute: 60000 milliseconds) */
#define MX_CONNECTION_TIMEOUT	60000 

#define MX_TAG_BARRIER		65535
#define MX_CONTEXT_BARRIER	65535

/*
	CONTEXT (16 bits) | RANK (16 bits) | TAG (32 bits)
*/

#define MX_TAG_BITS		32
#define MX_SOURCE_BITS		16

#define MX_32_BITS_MASK		0x00000000FFFFFFFFULL
#define MX_16_BITS_MASK		0x000000000000FFFFULL

#define MX_SOURCE_MASK   	0x0000FFFF00000000ULL
#define MX_TAG_MASK      	0x00000000FFFFFFFFULL

#define MX_ANY_SOURCE   	0xFFFF0000FFFFFFFFULL
#define MX_ANY_TAG      	0xFFFFFFFF00000000ULL

/*
 * A receive that completed with less than the message had. The status code says so only for some messages (Open-MX gives MX_STATUS_SUCCESS for a large one),
 * the lengths always do: msg_length is what was sent and xfer_length what fitted.
 */
#define MX_IS_TRUNCATED(status)	((status).code == MX_STATUS_TRUNCATED || (status).msg_length > (status).xfer_length)

/* get the tag from the bits */ 
#define MX_GET_TAG(match_bits, tag)                  \
{                                                    \
    tag = (int) (match_bits & MX_TAG_MASK);          \
}


/* get the rank from the bits */ 
#define MX_GET_SRC(match_bits, src)                     	   \
{                                                        	   \
    src = (int) ((match_bits & MX_SOURCE_MASK) >> MX_TAG_BITS);    \
}

/* send posting */
#define MX_SET_SEND_BITS(match_send, context, rankSrc, tag)	\
{								\
    match_send = context;					\
    match_send = match_send << MX_SOURCE_BITS;			\
    match_send = match_send | (rankSrc & MX_16_BITS_MASK);	\
    match_send = match_send << MX_TAG_BITS;			\
    match_send = match_send | (tag & MX_32_BITS_MASK);		\
}

/* receive posting */
#define MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)\
{									\
    match_recv = 0;                                                     \
    match_mask = ~match_recv;						\
    match_recv = context;                                               \
    match_recv = match_recv << MX_SOURCE_BITS;                          \
									\
    if (rankSrc == es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_ANY_SOURCE) {                   \
        match_mask &= MX_ANY_SOURCE;                                    \
    } else {                                                            \
        match_recv = match_recv | (rankSrc & MX_16_BITS_MASK);          \
    }                                                                   \
        								\
    match_recv = match_recv << MX_TAG_BITS;                             \
									\
    if (tag == es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_ANY_TAG) {                          \
        match_mask &= MX_ANY_TAG;                                       \
    } else {                                                            \
        match_recv = match_recv | (tag & MX_32_BITS_MASK);              \
    }                                                                   \
									\
    match_mask = match_mask;	                                        \
}

