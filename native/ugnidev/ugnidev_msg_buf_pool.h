
#ifndef _Included_ugnidev_msg_buf_pool_h
#define _Included_ugnidev_msg_buf_pool_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include <gni_pub.h>
#include "ugnidev_priv.h"
#include "ugnidev_util.h"
#include "ugnidev_debug.h"


typedef struct ugnidev_msg_buf_pool
{
	size_t 			max_size;	/* Maximum size of the buffer pool (in bytes) */
	size_t 			size;		/* Size of the buffer pool (in bytes) */
	size_t 			buf_len;	/* Length of each buffer in the pool (in bytes) */
	uint32_t 		num_buf;	/* Number of buffers in the pool */
	ugnidev_msg_buf_t	*first;
	ugnidev_msg_buf_t	*last;
} ugnidev_msg_buf_pool_t;


ugnidev_error_t create_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, size_t max_size, size_t size, size_t buf_len);
bool empty_msg_buf_pool(ugnidev_msg_buf_pool_t *pool);
ugnidev_error_t register_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, gni_nic_handle_t nic_hndl, gni_cq_handle_t dst_cq_hndl);
ugnidev_error_t deregister_msg_buf_pool(ugnidev_msg_buf_pool_t *pool, gni_nic_handle_t nic_hndl);
void destroy_msg_buf_pool(ugnidev_msg_buf_pool_t *pool);
ugnidev_error_t insert_new_msg_buf(ugnidev_msg_buf_pool_t *pool);
ugnidev_msg_buf_t* get_msg_buf(ugnidev_msg_buf_pool_t *pool);
void put_msg_buf(ugnidev_msg_buf_pool_t *pool, ugnidev_msg_buf_t *buf);


#endif

