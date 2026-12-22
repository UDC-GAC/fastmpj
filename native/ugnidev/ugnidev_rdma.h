
#ifndef _Included_ugnidev_rdma_h
#define _Included_ugnidev_rdma_h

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
#include "ugnidev_progress.h"
#include "ugnidev_reg_cache.h"
#include "ugnidev_debug.h"


/* 
 * On Aries systems, the maximum transaction size for FMA DM is 1 MB. Requests for 
 * larger transactions will return GNI_RC_SIZE_ERROR.
 *
 */
/* Cray MPI uses 1024 */
#define UGNIDEV_RDMA_THRESHOLD_VAR_NAME	"UGNIDEV_RDMA_THRESHOLD"
#define UGNIDEV_RDMA_THRESHOLD		2048				/* Threshold for switching from using FMA DM to BTE for RDMA */
#define UGNIDEV_RDMA_THRESHOLD_MIN	128				/* Minimum possible value for UGNIDEV_RDMA_THRESHOLD */
/* Cray MPI uses 65536 */
#define UGNIDEV_RDMA_THRESHOLD_MAX	65536				/* Maximum possible value for UGNIDEV_RDMA_THRESHOLD */


#define UGNIDEV_RDMA_GET_THRESHOLD_VAR_NAME	"UGNIDEV_RDMA_GET_MAX_MSG_SIZE"
#define UGNIDEV_RDMA_GET_THRESHOLD		32768				/* Threshold for switching from using RDMA GET to RDMA PUT */
#define UGNIDEV_RDMA_GET_THRESHOLD_MIN		UGNIDEV_RDMA_THRESHOLD_MIN	/* Minimum possible value for UGNIDEV_RDMA_GET_THRESHOLD */
#define UGNIDEV_RDMA_GET_THRESHOLD_MAX		16777216			/* Maximum possible value for UGNIDEV_RDMA_GET_THRESHOLD (16 MB) */


ugnidev_error_t rdma_get_threshold(uint32_t *rdma_threshold);
bool use_rdma_get(void *addr, uint32_t len);
ugnidev_msg_type_t rdma_eager_msg_type(uint32_t len);
ugnidev_msg_type_t rdma_rndzv_msg_type(void *addr, uint32_t len);
ugnidev_error_t post_rdma_get(struct ugnidev_req *request);
ugnidev_error_t post_rdma_put(struct ugnidev_req *request);
ugnidev_error_t rdma_eager_get_init(struct ugnidev_req *request);
ugnidev_error_t rdma_eager_put_init(struct ugnidev_req *request);
ugnidev_error_t rdma_eager_put_cts(struct ugnidev_req *request);
ugnidev_error_t rdma_eager_put_rtr(struct ugnidev_req *request);
ugnidev_error_t rdma_rndzv_get_init(struct ugnidev_req *request);
ugnidev_error_t rdma_rndzv_put_init(struct ugnidev_req *request);
ugnidev_error_t rdma_rndzv_put_cts(struct ugnidev_req *request);
ugnidev_error_t rdma_rndzv_put_rtr(struct ugnidev_req *request);
ugnidev_error_t rdma_rndzv_recv(struct ugnidev_req *request);
ugnidev_error_t rdma_progress_wait_list();


#endif

