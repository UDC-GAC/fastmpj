
#ifndef _Included_ugnidev_reg_cache_h
#define _Included_ugnidev_reg_cache_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include "ugnidev_priv.h"
#include "ugnidev_util.h"
#include "ugnidev_debug.h"

/* Initial size of the pre-allocated message buffer pool */
#define UGNIDEV_MSG_BUF_POOL_SIZE	1024


typedef struct ugnidev_reg_cache
{
	ugnidev_msg_buf_t	*first;
	ugnidev_msg_buf_t	*last;
	ugnidev_nic_t 		*nic;		/* GNI NIC device this regcache is using */
	uint32_t 		num_send_buf;	/* Number of send buffers in the registration cache */
	uint32_t 		num_recv_buf;	/* Number of recv buffers in the registration cache */
	uint32_t 		num_buf;	/* Total number of send buffers in the registration cache */
	int32_t 		max_nbuf;	/* Maximum number of message buffers in the registration cache */
	bool 			use_regcache;	/* Whether to use the registration cache or not */
	uint64_t		tries;		/* Number of cache acceses */
	uint64_t 		hits;		/* Number of cache hits */
} ugnidev_reg_cache_t;


ugnidev_error_t create_reg_cache(ugnidev_reg_cache_t *reg_cache, ugnidev_nic_t *nic, bool use_regcache, int32_t max_nbuf, int32_t mem_reg_max);
bool empty_reg_cache(ugnidev_reg_cache_t *reg_cache);
ugnidev_error_t get_reg_cache_msg_buf(ugnidev_reg_cache_t *reg_cache, struct ugnidev_req *request);
ugnidev_error_t put_reg_cache_msg_buf(ugnidev_reg_cache_t *reg_cache, struct ugnidev_req *request);
ugnidev_error_t destroy_reg_cache(ugnidev_reg_cache_t *reg_cache);

#endif

