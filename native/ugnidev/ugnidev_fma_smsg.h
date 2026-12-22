
#ifndef _Included_ugnidev_fma_smsg_h
#define _Included_ugnidev_fma_smsg_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <gni_pub.h>
#include "ugnidev_ep.h"
#include "ugnidev_req.h"
#include "ugnidev_priv.h"
#include "ugnidev_util.h"
#include "ugnidev_ptr_array.h"
#include "ugnidev_debug.h"

/*
 * From gni_pub.h:
 * Maximum length in bytes of a short message, this includes the 
 * length of the header plus data.
 * #define GNI_SMSG_MAX_SIZE       65535
 */
#define UGNIDEV_FMA_SMSG_MSG_SIZE_VAR_NAME	"UGNIDEV_FMA_SMSG_MAX_MSG_SIZE"
#define UGNIDEV_FMA_SMSG_MSG_SIZE		8192			/* Maximum message size that can be sent using FMA SMSG */
#define UGNIDEV_FMA_SMSG_MIN_MSG_SIZE		128			/* Minimum possible value for UGNIDEV_FMA_SMSG_MSG_SIZE */
#define UGNIDEV_FMA_SMSG_MAX_MSG_SIZE		GNI_SMSG_MAX_SIZE	/* Maximum possible value for UGNIDEV_FMA_SMSG_MSG_SIZE */

#define UGNIDEV_FMA_SMSG_CREDITS_VAR_NAME	"UGNIDEV_FMA_SMSG_CREDITS"
#define UGNIDEV_FMA_SMSG_CREDITS		32		/* This is the default value used in Open MPI */
#define UGNIDEV_FMA_SMSG_MIN_CREDITS		8
#define UGNIDEV_FMA_SMSG_MAX_CREDITS		256

/*
 * From gni_pub.h:
 * #define FMA_SMSG_MAX_RETRANS_DEFAULT 10
 */
#define UGNIDEV_FMA_SMSG_RETRANS_COUNT_VAR_NAME	"UGNIDEV_FMA_SMSG_RETRANS_COUNT"
#define UGNIDEV_FMA_SMSG_RETRANS_COUNT		16		/* This is the default value used in Open MPI */
#define UGNIDEV_FMA_SMSG_MIN_RETRANS_COUNT	8
#define UGNIDEV_FMA_SMSG_MAX_RETRANS_COUNT	64


ugnidev_error_t fma_smsg_setup(ugnidev_nic_t *nic, uint32_t num_ranks, uint32_t *fma_smsg_max_msg_size);
ugnidev_error_t fma_smsg_alloc_mboxes(ugnidev_nic_t *nic, ugnidev_endpoint_t *endpoints, uint32_t num_ranks, gni_cq_handle_t dst_cq_handle);
ugnidev_error_t fma_smsg_dealloc_mboxes(ugnidev_nic_t *nic);
ugnidev_error_t fma_smsg_init(ugnidev_endpoint_t *ep);
ugnidev_error_t fma_smsg_send(void *data, uint32_t len, struct ugnidev_req *request);
ugnidev_error_t fma_smsg_progress_send_wait_list(ugnidev_endpoint_t *ep);

#endif

