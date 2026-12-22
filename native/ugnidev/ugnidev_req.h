
#ifndef _Included_ugnidev_req_h
#define _Included_ugnidev_req_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include "ugnidev.h"
#include "ugnidev_priv.h"
#include "ugnidev_ep.h"
#include "ugnidev_req_list.h"
#include "ugnidev_debug.h"


typedef enum ugnidev_req_type {
	UGNIDEV_REQ_SEND,
	UGNIDEV_REQ_RECV
} ugnidev_req_type_t;

typedef enum ugnidev_req_state {
	UGNIDEV_REQ_STATE_COMPLETED,
	UGNIDEV_REQ_STATE_POSTED,
	UGNIDEV_REQ_STATE_MATCHED,
	UGNIDEV_REQ_STATE_UNEXP
} ugnidev_req_state_t;

struct ugnidev_req
{
	void			*list;		/* Pointer to the list this request is inserted in */
	ugnidev_endpoint_t 	*ep;		/* Pointer to the endpoint this request is using */
	ugnidev_req_type_t	type;		/* UGNIDEV_REQ_SEND | UGNIDEV_REQ_RECV */
	ugnidev_req_state_t	state;		/* COMPLETED | POSTED | MATCHED | UNEXP */
	bool			remove;		/* Whether to remove the request */
	void			*buf_addr;	/* Pointer to the user buffer */
	size_t   		buf_len;	/* User buffer length (in bytes) */
	uint32_t 		tag_mask;	/* Mask for matching (only for receive requests) */
	ugnidev_msg_header_t	msg_header;	/* Message header */
	ugnidev_ctrl_msg_t	ctrl_msg;	/* Control message */
	gni_post_descriptor_t	post_desc;	/* Post descriptor */
	ugnidev_msg_buf_t 	*msg_buf;	/* Pointer to a message buffer */
	struct ugnidev_req	*next;
};

void prepare_send_req(ugnidev_endpoint_t *ep,  void *buf, uint32_t len, uint32_t tag, struct ugnidev_req *request);
void prepare_recv_req(ugnidev_endpoint_t *ep, void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, struct ugnidev_req *request);
void prepare_recv_unexp_req(ugnidev_endpoint_t *ep, ugnidev_msg_header_t* msg_header, struct ugnidev_req *request);
ugnidev_error_t finish_req(struct ugnidev_req *request);
void print_req(struct ugnidev_req *request);

#endif

