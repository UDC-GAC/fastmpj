
#ifndef _Included_ugnidev_progress_h
#define _Included_ugnidev_progress_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <gni_pub.h>
#include "ugnidev_ep.h"
#include "ugnidev_req.h"
#include "ugnidev_req_list.h"
#include "ugnidev_list.h"
#include "ugnidev_util.h"
#include "ugnidev_priv.h"
#include "ugnidev_rdma.h"
#include "ugnidev_fma_smsg.h"
#include "ugnidev_msg_buf_pool.h"
#include "ugnidev_ptr_array.h"
#include "ugnidev_reg_cache.h"
#include "ugnidev_debug.h"


ugnidev_error_t ugnidev_progress(struct ugnidev_req *request, gni_cq_handle_t local_cq, gni_cq_handle_t dst_cq);
ugnidev_error_t ugnidev_process_local_cq(gni_cq_handle_t local_cq);
ugnidev_error_t ugnidev_process_dst_cq(gni_cq_handle_t dst_cq);


#endif

