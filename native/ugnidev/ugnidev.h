
#ifndef _Included_ugnidev_h
#define _Included_ugnidev_h

#include <stdint.h>
#include "ugnidev_priv.h"
#include "ugnidev_req.h"

/* Wild Cards */
#define UGNIDEV_ANY_RANK	0xFFFFFFFFU	/* Wild card for receiving from any rank */
#define UGNIDEV_TAG_MASK_ANY	0x00000000U	/* Mask for matching with any tag value */
#define UGNIDEV_TAG_MASK_ALL	0xFFFFFFFFU	/* Mask for matching against the entire tag value */


/* Status info */
typedef struct ugnidev_status
{
	uint32_t peer_rank;	/* Rank of the remote peer (only for receive requests) */
	uint32_t tag;		/* Message tag */
	uint32_t len;		/* Message length (in bytes) */
} ugnidev_status_t;

/* Communication handle (opaque) */
typedef struct ugnidev_req* ugnidev_req_t;

/* Public API */
ugnidev_error_t UGNIDEV_Init(uint32_t rank, uint32_t nranks, uint32_t local_nranks, const char *hostfile);
ugnidev_error_t UGNIDEV_Finalize(void);

ugnidev_error_t UGNIDEV_Isend (void *buf, uint32_t len, uint32_t rank, uint32_t tag, ugnidev_req_t *request);
ugnidev_error_t UGNIDEV_Issend(void *buf, uint32_t len, uint32_t rank, uint32_t tag, ugnidev_req_t *request);
ugnidev_error_t UGNIDEV_Irecv (void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_req_t *request);
ugnidev_error_t UGNIDEV_Send  (void *buf, uint32_t len, uint32_t rank, uint32_t tag);
ugnidev_error_t UGNIDEV_Ssend (void *buf, uint32_t len, uint32_t rank, uint32_t tag);
ugnidev_error_t UGNIDEV_Recv  (void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status);

ugnidev_error_t UGNIDEV_Wait(ugnidev_req_t *request, ugnidev_status_t *status);
ugnidev_error_t UGNIDEV_Test(ugnidev_req_t *request, ugnidev_status_t *status);

ugnidev_error_t UGNIDEV_Iprobe(uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status);
ugnidev_error_t UGNIDEV_Probe (uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status);

#endif

