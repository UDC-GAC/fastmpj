
#include "ugnidev_req.h"
#include "ugnidev_util.h"


void prepare_send_req(ugnidev_endpoint_t *ep,  void *buf, uint32_t len, uint32_t tag, struct ugnidev_req *request)
{
	request->ep = ep;
	request->type = UGNIDEV_REQ_SEND;
	request->state = UGNIDEV_REQ_STATE_POSTED;
	request->remove = false;
	request->buf_addr = buf;
	request->buf_len = len;
	request->tag_mask = UGNIDEV_TAG_MASK_ALL;
	request->msg_header.type = UGNIDEV_MSG_EAGER_FMA_SMSG;
	request->msg_header.peer_rank = ep->nic->rank;
	request->msg_header.tag = tag;
	request->msg_header.len = len;
	request->msg_buf = NULL;
}

void prepare_recv_req(ugnidev_endpoint_t *ep, void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, struct ugnidev_req *request)
{
	request->ep = ep;
	request->type = UGNIDEV_REQ_RECV;
	request->state = UGNIDEV_REQ_STATE_POSTED;
	request->remove = false;
	request->buf_addr = buf;
	request->buf_len = len;
	request->tag_mask = tag_mask;
	request->msg_header.type = UGNIDEV_MSG_EAGER_FMA_SMSG;
	request->msg_header.peer_rank = rank;
	request->msg_header.tag = tag;
	request->msg_header.len = len;
	request->msg_buf = NULL;
}

void prepare_recv_unexp_req(ugnidev_endpoint_t *ep, ugnidev_msg_header_t* msg_header, struct ugnidev_req *request)
{
	request->ep = ep;
	request->type = UGNIDEV_REQ_RECV;
	request->state = UGNIDEV_REQ_STATE_UNEXP;
	request->remove = false;
	request->buf_addr = NULL;
	request->buf_len = 0;
	request->tag_mask = UGNIDEV_TAG_MASK_ALL;
	request->msg_header.type = msg_header->type;
	request->msg_header.peer_rank = msg_header->peer_rank;
	request->msg_header.tag = msg_header->tag;
	request->msg_header.len = msg_header->len;
	request->msg_buf = NULL;
}

ugnidev_error_t finish_req(struct ugnidev_req *request)
{
	ugnidev_error_t rc;

	if(request->remove == true)
	{
		LOG_TRACE("Finishing request 0x%x",request);

		if(request->list != NULL)
		{
			rc = remove_req((ugnidev_req_list_t*)request->list, request, true);
			if (rc != UGNIDEV_OK)
				return rc;
		}
		return UGNIDEV_OK;
	}
	
	request->remove = true;

	return UGNIDEV_OK;
}

void print_req(struct ugnidev_req *request)
{
	LOG_TRACE("0x%x: type %s, state %s, remove %d, tag_mask 0x%x, msg_hdr.type %s, msg_hdr.peer_rank %u, msg_hdr.tag 0x%x, msg_hdr.len %u\n", request, get_req_type_str(request->type), get_req_state_str(request->state), request->remove, request->tag_mask, get_msg_type_str(request->msg_header.type), request->msg_header.peer_rank, request->msg_header.tag, request->msg_header.len);
}

