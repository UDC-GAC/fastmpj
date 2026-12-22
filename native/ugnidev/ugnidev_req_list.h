
#ifndef _Included_ugnidev_req_list_h
#define _Included_ugnidev_req_list_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include "ugnidev_priv.h"
#include "ugnidev_debug.h"

/* Initial size (in bytes) of the pre-allocated request pool */
#define UGNIDEV_REQ_POOL_SIZE		524288		/* 512 KB */


typedef struct ugnidev_req_list {
	struct ugnidev_req	*first;
	struct ugnidev_req	*last;
	uint32_t 		size;		/* Size of the list (i.e., number of elements) */
} ugnidev_req_list_t;


ugnidev_error_t create_req_list(ugnidev_req_list_t *list);
bool empty_req_list(ugnidev_req_list_t *list);
uint32_t get_req_list_size(ugnidev_req_list_t *list);
struct ugnidev_req* insert_req(ugnidev_req_list_t *list);
void prepend_req(ugnidev_req_list_t *list, struct ugnidev_req* request);
void append_req(ugnidev_req_list_t *list, struct ugnidev_req* request);
ugnidev_error_t remove_req(ugnidev_req_list_t *list, struct ugnidev_req* request, bool free_request);
void destroy_req_list(ugnidev_req_list_t *list);
struct ugnidev_req* match_unexp_req(ugnidev_req_list_t *list, uint32_t rank, uint32_t tag, uint32_t tag_mask, bool remove);
struct ugnidev_req* match_posted_req(ugnidev_req_list_t *list, ugnidev_msg_header_t *msg_header, bool remove);
struct ugnidev_req* search_matched_req(ugnidev_req_list_t *list, ugnidev_msg_header_t *msg_header, bool remove);


#endif

