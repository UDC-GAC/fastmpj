
#include "ugnidev_self.h"


extern ugnidev_req_list_t send_req_list;
extern ugnidev_req_list_t posted_recv_req_list;
extern ugnidev_req_list_t unexp_recv_req_list;
extern ugnidev_req_list_t compl_recv_req_list;

ugnidev_error_t self_send(struct ugnidev_req *send_req)
{
	ugnidev_error_t rc;
	struct ugnidev_req *recv_req;

	/* First check the posted recv list and remove request if found */
	recv_req = match_posted_req(&posted_recv_req_list, &send_req->msg_header, true);

	if(recv_req == NULL)
	{
		LOG_TRACE("Unexpected message (self send)");

		/* Add request to the unexpected list */
		if ((recv_req = insert_req(&unexp_recv_req_list)) == NULL)
			return UGNIDEV_ERR_OUT_OF_MEMORY;

		/* Prepare the unexpected recv request */
		prepare_recv_unexp_req(send_req->ep,  &send_req->msg_header, recv_req);
		/* Set send request as matched */
		send_req->state = UGNIDEV_REQ_STATE_MATCHED;
	}
	else
	{
		LOG_TRACE("Preposted message (self send)");

		/* Copy the data from the send buffer to the user buffer */
		memcpy(recv_req->buf_addr, send_req->buf_addr, send_req->buf_len);
		/* Set both requests as completed */
		send_req->state = recv_req->state = UGNIDEV_REQ_STATE_COMPLETED;
		/* Both requests can be removed */
		send_req->remove = recv_req->remove = true;
		/* Append the recv request to the completed list */
		append_req(&compl_recv_req_list, recv_req);
	}

	LOG_DEBUG("Self send: rank %u, tag 0x%x, len %u (req 0x%x, remove %d)", send_req->msg_header.peer_rank, send_req->msg_header.tag, send_req->msg_header.len, send_req, send_req->remove);

	return UGNIDEV_OK;
}

ugnidev_error_t self_recv(struct ugnidev_req *recv_req)
{
	ugnidev_error_t rc;
	struct ugnidev_req* send_req;

	LOG_TRACE("Unexpected message (self recv)");

	/* Search the corresponding send request in the posted send list */
	send_req = search_matched_req(&send_req_list, &recv_req->msg_header, false);

	if(send_req == NULL)
		ERROR(UGNIDEV_ERR_NOT_FOUND, "Request not found");

	if(send_req->state != UGNIDEV_REQ_STATE_MATCHED)
		ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request state: %s", get_req_state_str(send_req->state));

	/* Copy the data from the send buffer to the user buffer */
	memcpy(recv_req->buf_addr, send_req->buf_addr, send_req->buf_len);
	/* Set both requests as completed */
	send_req->state = recv_req->state = UGNIDEV_REQ_STATE_COMPLETED;
	/* Both requests can be removed */
	send_req->remove = recv_req->remove = true;
	/* Append the recv request to the completed list */
	append_req(&compl_recv_req_list, recv_req);

	LOG_DEBUG("Self recv: rank %u, tag 0x%x, tag_mask 0x%x, len %u (req 0x%x, remove %d)", recv_req->msg_header.peer_rank, recv_req->msg_header.tag, recv_req->tag_mask, recv_req->msg_header.len, recv_req, recv_req->remove);

	return UGNIDEV_OK;
}

