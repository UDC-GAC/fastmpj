
#include "ugnidev_progress.h"


char cq_err_str[UGNIDEV_CQ_ERR_STR_LENGTH];
extern uint32_t	my_rank;
extern uint32_t num_ranks;
extern ugnidev_endpoint_t* peer_endpoints;
extern ugnidev_req_list_t send_req_list;
extern ugnidev_req_list_t posted_recv_req_list;
extern ugnidev_req_list_t unexp_recv_req_list;
extern ugnidev_req_list_t compl_recv_req_list;
extern ugnidev_list_t rdma_wait_list;
extern ugnidev_ptr_array_t smsg_pending_list;
extern ugnidev_msg_buf_pool_t unexp_shared_pool;
extern ugnidev_msg_buf_pool_t eager_send_pool;
extern ugnidev_msg_buf_pool_t eager_recv_pool;
extern ugnidev_reg_cache_t regcache;

static inline ugnidev_error_t ugnidev_process_smsg(ugnidev_endpoint_t *ep, bool clear_out);


static ugnidev_error_t handle_dst_cq_overrun(gni_cq_handle_t dst_cq)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	gni_cq_entry_t event_data;
	int i;

	/* Clear out the destination CQ */
	do {
		rc_gni = GNI_CqGetEvent(dst_cq, &event_data);

		if (rc_gni != GNI_RC_SUCCESS && rc_gni != GNI_RC_NOT_DONE)
			ERROR(UGNIDEV_ERR_GNI, "CQ overrun condition can not be recovered. GNI_CqGetEvent returned error %d: %s (inst_id %u, msg_id %u)", rc_gni, gni_err_str[rc_gni], GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));

	} while (rc_gni != GNI_RC_NOT_DONE);

	for (i = 0; i<num_ranks; i++)
	{
	       	if (peer_endpoints[i].state != UGNIDEV_EP_STATE_CONNECTED)
			continue;

		/* Clear out the FMA SMSG mailbox on this endpoint */
		rc = ugnidev_process_smsg(&peer_endpoints[i], true);
		if (rc != UGNIDEV_OK)
			return rc;
    	}

	return UGNIDEV_OK;
}

static ugnidev_error_t get_cq_err(gni_cq_handle_t cq, gni_cq_entry_t event_data, gni_return_t rc_gni, bool handle_overrun)
{
	ugnidev_error_t rc;
	gni_return_t err;

	if (rc_gni == GNI_RC_ERROR_RESOURCE || GNI_CQ_OVERRUN(event_data))
	{
		/* CQ overrun condition has occurred */
		if(handle_overrun == false)
			ERROR(UGNIDEV_ERR_GNI, "GNI_CqGetEvent returned error %d: %s (CQ_OVERRUN detected, inst_id %u, msg_id %u)", rc_gni, gni_err_str[rc_gni], GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));

		/* 
		 * If handle_overrun is true, then this CQ should be a destination CQ. So, we can 
		 * try to recover from the overrun condition.
		 */
		LOG_WARN("Detected CQ overrun. Recovering...");

		rc = handle_dst_cq_overrun(cq);
		if (rc != UGNIDEV_OK)
			return rc;
	}

	/* Print a user understandable error message (if it is possible) */
	err = GNI_CqErrorStr(event_data, cq_err_str, UGNIDEV_CQ_ERR_STR_LENGTH);

	if (err != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CqGetEvent returned error %d: %s (inst_id %u, msg_id %u)", rc_gni, gni_err_str[rc_gni], GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));

	ERROR(UGNIDEV_ERR_GNI, "GNI_CqGetEvent returned error %d: %s (GNI_CqErrorStr: %s, inst_id %u, msg_id %u)", rc_gni, gni_err_str[rc_gni], cq_err_str, GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));
}

static inline ugnidev_error_t ugnidev_process_smsg(ugnidev_endpoint_t *ep, bool clear_out)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	uint8_t smsg_tag;
	uintptr_t header_ptr;
	void *data = NULL;
	ugnidev_msg_header_t msg_header;
	ugnidev_ctrl_msg_t* ctrl_msg = NULL;
	struct ugnidev_req* request = NULL;
	
	/*
	 * From gni_pub.h:
	 *
	 * Note: The SMSG interface uses the FMA mechanism with adaptive routing. This
	 * allows SMSG messages to arrive out of order at the target node. Therefore, it is
	 * possible for completion events to be delivered to the remote completion queue
	 * while GNI_SmsgGetNext reports that no new messages are available. To handle
	 * this case when using remote events to detect the arrival of SMSG sends, be sure to
	 * clear all messages from an endpoint using GNI_SmsgGetNext after receiving
	 * each remote completion event.
	 */
	do
	{
		smsg_tag = GNI_SMSG_ANY_TAG;

		/* Obtain the next available SMSG message */
		rc_gni = GNI_SmsgGetNextWTag(ep->gni_ep_handle, (void **) &header_ptr, &smsg_tag);

		if (rc_gni == GNI_RC_NOT_DONE)
			break;

		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgGetNextWTag returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

		/* Get the message header */
		msg_header = ((ugnidev_msg_header_t*) header_ptr)[0];

		LOG_DEBUG("Received SMSG message: msg_type %s, peer_rank %u, tag 0x%x, len %u", get_msg_type_str(msg_header.type), msg_header.peer_rank, msg_header.tag, msg_header.len);

		if(smsg_tag != msg_header.type)
			ERROR(UGNIDEV_ERR_INTERNAL, "smsg_tag (%u) != msg_header.type (%u)", smsg_tag, msg_header.type);

		/* Get a pointer to the received data */	
		data = (void *)((uintptr_t)header_ptr + MSG_HEADER_SIZE);

		switch (smsg_tag)
		{
			/* An EAGER message sent with FMA SMSG has been received */
			case UGNIDEV_MSG_EAGER_FMA_SMSG:
			{
				/* First check the posted recv list and remove request if found */
				request = match_posted_req(&posted_recv_req_list, &msg_header, true);

				if(request == NULL)
				{
					LOG_TRACE("Unexpected EAGER FMA MSG");

					/* Add request to the unexpected list */
					if ((request = insert_req(&unexp_recv_req_list)) == NULL)
						return UGNIDEV_ERR_OUT_OF_MEMORY;

					/* Prepare the unexpected recv request */
					prepare_recv_unexp_req(ep, &msg_header, request);
					
					/* Get a message buffer from the unexpected pool */ 
					request->msg_buf = get_msg_buf(&unexp_shared_pool);

					if(request->msg_buf == NULL)
					{
						/* Out of unexpected buffers */
						LOG_WARN("Out of unexpected buffers");

						rc = insert_new_msg_buf(&unexp_shared_pool);
						if (rc != UGNIDEV_OK)
							return rc;

						request->msg_buf = get_msg_buf(&unexp_shared_pool);
					}

					/* Copy the unexpected received data to the message buffer */
					memcpy(request->msg_buf->buf_addr, data, msg_header.len);
					/* Set this recv request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
				}
				else
				{
					LOG_TRACE("Preposted EAGER FMA MSG");
					/* Copy the received data to the user buffer */
					memcpy(request->buf_addr, data, msg_header.len);
					/* Set this recv request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
					/* Append the request to the completed list */
					append_req(&compl_recv_req_list, request);
					/* This request can be removed */
					request->remove = true;
				}
			}break;

			/* A control message of the EAGER protocol has been received */
			case UGNIDEV_MSG_EAGER_PUT_INIT:
			case UGNIDEV_MSG_EAGER_GET_INIT:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				/* First check the posted recv list but do not remove request if found */
				request = match_posted_req(&posted_recv_req_list, &msg_header, false);

				if(request == NULL)
				{
					LOG_TRACE("Unexpected EAGER PUT/GET INIT MSG");

					/* Add request to the unexpected list */
					if ((request = insert_req(&unexp_recv_req_list)) == NULL)
						return UGNIDEV_ERR_OUT_OF_MEMORY;

					/* Prepare the unexpected recv request */
					prepare_recv_unexp_req(ep, &msg_header, request);
				}
				else
				{
					LOG_TRACE("Preposted EAGER PUT/GET INIT MSG");
					/* Set this recv request as matched */
					request->state = UGNIDEV_REQ_STATE_MATCHED;
				}

				/* Save the ctrl message */
				request->ctrl_msg.send_req = ctrl_msg->send_req;
				request->ctrl_msg.buf_addr = ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;
				request->ctrl_msg.recv_req = (uint64_t) request;

				/* Get a message buffer from the EAGER pool */
				request->msg_buf = get_msg_buf(&eager_recv_pool);

				if(request->msg_buf == NULL)
				{
					/* Out of buffers */
					LOG_WARN("Out of buffers in the EAGER pool");

					if(request->state != UGNIDEV_REQ_STATE_MATCHED)
					{
						/* Append this RDMA request to the wait list */
						append_item(&rdma_wait_list, (void*)request);
						break;
					}

					/* This recv request has been already matched */

					rc = get_reg_cache_msg_buf(&regcache, request);
					if (rc != UGNIDEV_OK)
					{
						if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
							return rc;

						/* Out of memory registrations */
						LOG_WARN("Out of memory registrations");
						/* Append this RDMA request to the wait list */
						append_item(&rdma_wait_list, (void*)request);
						break;
					}
				}

				if(request->msg_header.type == UGNIDEV_MSG_EAGER_GET_INIT)
				{
					if(request->msg_buf->from_pool == true || use_rdma_get(request->msg_buf->buf_addr, request->msg_buf->buf_len) == true)
					{
						/* Post RDMA GET */
						rc = post_rdma_get(request);
						if (rc != UGNIDEV_OK)
							return rc;	
					}
					else
					{
						/* Fallback to RDMA PUT: send control message MSG_EAGER_PUT_RTR */
						rc = rdma_eager_put_rtr(request);
						if (rc != UGNIDEV_OK)
							return rc;
					}
				}
				else
				{
					/* Send control message: MSG_EAGER_PUT_CTS */
					rc = rdma_eager_put_cts(request);
					if (rc != UGNIDEV_OK)
						return rc;
				}
			}break;
			case UGNIDEV_MSG_EAGER_PUT_CTS:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				request = (struct ugnidev_req*) ctrl_msg->send_req;
			
				/* Save the ctrl message */
				request->ctrl_msg.recv_req = (uint64_t) ctrl_msg->recv_req;
				request->ctrl_msg.buf_addr = (uint64_t) ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;

				if(request->msg_buf == NULL)
				{
					/* Get a message buffer from the EAGER pool */
					request->msg_buf = get_msg_buf(&eager_send_pool);

					if(request->msg_buf == NULL)
					{
						/* Out of buffers */
						LOG_WARN("Out of buffers in the EAGER pool");

						rc = get_reg_cache_msg_buf(&regcache, request);
						if (rc != UGNIDEV_OK)
						{
							if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
								return rc;

							/* Out of memory registrations */
							LOG_WARN("Out of memory registrations");
							/* Append this RDMA request to the wait list */
							append_item(&rdma_wait_list, (void*)request);
							break;
						}
						/* Set this send request as matched */
						request->state = UGNIDEV_REQ_STATE_MATCHED;
					}
					else
					{
						/* Copy the user data to the message buffer */
						memcpy(request->msg_buf->buf_addr, request->buf_addr, request->buf_len);
						/* Set this send request as completed */
						request->state = UGNIDEV_REQ_STATE_COMPLETED;
					}
				}

				/* Post RDMA PUT */
				rc = post_rdma_put(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_EAGER_PUT_RTR:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				request = (struct ugnidev_req*) ctrl_msg->send_req;

				/* This means to fallback to RDMA PUT (RDMA GET can not be used in receiver side) */
				request->msg_header.type = UGNIDEV_MSG_EAGER_PUT_INIT;

				/* Save the ctrl message */
				request->ctrl_msg.recv_req = (uint64_t) ctrl_msg->recv_req;
				request->ctrl_msg.buf_addr = (uint64_t) ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;

				/* Post RDMA PUT */
				rc = post_rdma_put(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_EAGER_PUT_END:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req);

				request = (struct ugnidev_req*) ctrl_msg->recv_req;

				if(request->state == UGNIDEV_REQ_STATE_MATCHED)
				{
					if(request->msg_buf->from_pool == true)
					{
						/* Copy the received data from the message buffer to the user buffer */
						memcpy(request->buf_addr, request->msg_buf->buf_addr, request->msg_header.len);
						/* Put the message buffer back to the EAGER pool */
						put_msg_buf(&eager_recv_pool, request->msg_buf);
					}
					else
					{
						/* Put the message buffer back to the regcache */
						rc = put_reg_cache_msg_buf(&regcache, request);
						if (rc != UGNIDEV_OK)
							return rc;
					}

					/* Remove this recv request from the posted list */
					rc = remove_req(&posted_recv_req_list, request, false);
					if (rc != UGNIDEV_OK)
						return rc;
					/* Append this recv request to the completed list */
					append_req(&compl_recv_req_list, request);					
				}

				/* Set this recv request as completed */
				request->state = UGNIDEV_REQ_STATE_COMPLETED;

				/* This recv request can be finished */
				rc = finish_req(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_EAGER_GET_END:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req);

				request = (struct ugnidev_req*) ctrl_msg->send_req;

				/* Put the message buffer back to the EAGER pool */
				put_msg_buf(&eager_send_pool, request->msg_buf);

				/* This send request can be finished */
				rc = finish_req(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;

			/* A control message of the RENDEZVOUS protocol has been received */
			case UGNIDEV_MSG_RNDZV_PUT_INIT:
			case UGNIDEV_MSG_RNDZV_GET_INIT:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				/* First check the posted recv list but do not remove request if found */
				request = match_posted_req(&posted_recv_req_list, &msg_header, false);

				if(request == NULL)
				{
					LOG_TRACE("Unexpected RNDZV PUT/GET INIT MSG");

					/* Add request to the unexpected list */
					if ((request = insert_req(&unexp_recv_req_list)) == NULL)
						return UGNIDEV_ERR_OUT_OF_MEMORY;

					/* Prepare the unexpected recv request */
					prepare_recv_unexp_req(ep, &msg_header, request);
				}
				else
				{
					LOG_TRACE("Preposted RNDZV PUT/GET INIT MSG");
					/* Set this recv request as matched */
					request->state = UGNIDEV_REQ_STATE_MATCHED;
				}

				/* Save the ctrl message */
				request->ctrl_msg.send_req = ctrl_msg->send_req;
				request->ctrl_msg.buf_addr = ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;
				request->ctrl_msg.recv_req = (uint64_t) request;

				if(request->state == UGNIDEV_REQ_STATE_MATCHED)
				{
					rc = get_reg_cache_msg_buf(&regcache, request);
					if (rc != UGNIDEV_OK)
					{
						if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
							return rc;

						/* Out of memory registrations */
						LOG_WARN("Out of memory registrations");
						/* Append this RDMA request to the wait list */
						append_item(&rdma_wait_list, (void*)request);
						break;
					}

					/* Process this recv request */
					rc = rdma_rndzv_recv(request);
					if (rc != UGNIDEV_OK)
						return rc;
				}
			}break;
			case UGNIDEV_MSG_RNDZV_PUT_CTS:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				request = (struct ugnidev_req*) ctrl_msg->send_req;

				/* Save the ctrl message */
				request->ctrl_msg.recv_req = (uint64_t) ctrl_msg->recv_req;
				request->ctrl_msg.buf_addr = (uint64_t) ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;
				/* Set this send request as matched */
				request->state = UGNIDEV_REQ_STATE_MATCHED;

				if(request->msg_buf == NULL)
				{
					rc = get_reg_cache_msg_buf(&regcache, request);
					if (rc != UGNIDEV_OK)
					{
						if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
							return rc;

						/* Out of memory registrations */
						LOG_WARN("Out of memory registrations");
						/* Append this RDMA request to the wait list */
						append_item(&rdma_wait_list, (void*)request);
						break;
					}
				}

				/* Post RDMA PUT */
				rc = post_rdma_put(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_RNDZV_PUT_RTR:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req, ctrl_msg->buf_addr, ctrl_msg->mem_handle.qword1, ctrl_msg->mem_handle.qword2);

				request = (struct ugnidev_req*) ctrl_msg->send_req;

				/* This means to fallback to RDMA PUT (RDMA GET can not be used in receiver side) */
				request->msg_header.type = UGNIDEV_MSG_RNDZV_PUT_INIT;

				/* Save the ctrl message */
				request->ctrl_msg.recv_req = (uint64_t) ctrl_msg->recv_req;
				request->ctrl_msg.buf_addr = (uint64_t) ctrl_msg->buf_addr;
				request->ctrl_msg.mem_handle = ctrl_msg->mem_handle;
				/* Set this send request as matched */
				request->state = UGNIDEV_REQ_STATE_MATCHED;

				/* Post RDMA PUT */
				rc = post_rdma_put(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_RNDZV_PUT_END:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req);

				request = (struct ugnidev_req*) ctrl_msg->recv_req;

				/* Remove this recv request from the posted list */				
				rc = remove_req(&posted_recv_req_list, request, false);
				if (rc != UGNIDEV_OK)
					return rc;
				/* Append this recv request to the completed list */
				append_req(&compl_recv_req_list, request);
				/* Set this recv request as completed */
				request->state = UGNIDEV_REQ_STATE_COMPLETED;
				/* Put the message buffer back to the regcache */
				rc = put_reg_cache_msg_buf(&regcache, request);
				if (rc != UGNIDEV_OK)
					return rc;

				/* This recv request can be finished */
				rc = finish_req(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			case UGNIDEV_MSG_RNDZV_GET_END:
			{
				ctrl_msg = (ugnidev_ctrl_msg_t*) data;

				LOG_DEBUG("Recv ctrl msg: send_req 0x%x, recv_req 0x%x", ctrl_msg->send_req, ctrl_msg->recv_req);

				request = (struct ugnidev_req*) ctrl_msg->send_req;

				/* Set this send request as completed */
				request->state = UGNIDEV_REQ_STATE_COMPLETED;
				/* Put the message buffer back to the regcache */
				rc = put_reg_cache_msg_buf(&regcache, request);
				if (rc != UGNIDEV_OK)
					return rc;

				/* This send request can be finished */
				rc = finish_req(request);
				if (rc != UGNIDEV_OK)
					return rc;
			}break;
			default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(smsg_tag), smsg_tag);
		}

		/* Release the SMSG message */
		rc_gni = GNI_SmsgRelease(ep->gni_ep_handle);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgRelease returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	}while(clear_out);

	return UGNIDEV_OK;
}

ugnidev_error_t ugnidev_process_local_cq(gni_cq_handle_t local_cq)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	gni_cq_entry_t event_data;
	struct ugnidev_req* request = NULL;
	gni_post_descriptor_t *post_desc = NULL;

	rc_gni = GNI_CqGetEvent(local_cq, &event_data);

	if (rc_gni == GNI_RC_NOT_DONE)
		return UGNIDEV_OK;

	if (rc_gni != GNI_RC_SUCCESS || GNI_CQ_OVERRUN(event_data))
		/* An error occurred getting the event */
		return get_cq_err(local_cq, event_data, rc_gni, false);

	LOG_DEBUG("Local CQ: got event type inst_id %u, msg_id %u", GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));

	switch(GNI_CQ_GET_TYPE(event_data))
	{
		case GNI_CQ_EVENT_TYPE_POST:
		{
			/*
			 * User data component:
			 * Contains the data value from the associated local endpoint. Defaults to the instance ID 
			 * of receiver's CDM, but can be changed per endpoint through the GNI_EpSetEventData interface.
			 */

			/* Complete the event and get the post descriptor from the event queue */
			rc_gni = GNI_GetCompleted(local_cq, event_data, &post_desc);
			if (rc_gni != GNI_RC_SUCCESS)
				ERROR(UGNIDEV_ERR_GNI, "GNI_GetCompleted returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

			request = (struct ugnidev_req*) post_desc->post_id;

			LOG_DEBUG("Local CQ: event type POST, post_id 0x%x, msg_type %s", post_desc->post_id, get_msg_type_str(request->msg_header.type));
			print_req(request);

			switch (request->msg_header.type)
			{
				case UGNIDEV_MSG_EAGER_PUT_INIT:
				{
					/* Prepare control message to end this transaction in the receiver side */
					request->msg_header.type = UGNIDEV_MSG_EAGER_PUT_END;

					LOG_DEBUG("Send ctrl msg: send_req 0x%x, recv_req 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req);

					/* Send control message through FMA SMSG */
					rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
					if (rc != UGNIDEV_OK)
						return rc;

					if(request->msg_buf->from_pool == true)
						/* Put the message buffer back to the EAGER pool */
						put_msg_buf(&eager_send_pool, request->msg_buf);
					else
					{
						/* Set this send request as completed */
						request->state = UGNIDEV_REQ_STATE_COMPLETED;
						/* Put the message buffer back to the regcache */
						rc = put_reg_cache_msg_buf(&regcache, request);
						if (rc != UGNIDEV_OK)
							return rc;
					}
				}break;
				case UGNIDEV_MSG_EAGER_GET_INIT:
				{
					/* Prepare control message to end this transaction in the send side */
					request->msg_header.type = UGNIDEV_MSG_EAGER_GET_END;

					LOG_DEBUG("Send ctrl msg: send_req 0x%x, recv_req 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req);

					/* Send control message through FMA SMSG */
					rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
					if (rc != UGNIDEV_OK)
						return rc;

					if(request->state == UGNIDEV_REQ_STATE_MATCHED)
					{
						if(request->msg_buf->from_pool == true)
						{
							/* Copy the received data from the message buffer to the user buffer */
							memcpy(request->buf_addr, request->msg_buf->buf_addr, request->msg_header.len);
							/* Put the message buffer back to the EAGER pool */
							put_msg_buf(&eager_recv_pool, request->msg_buf);
						}
						else
						{
							/* Put the message buffer back to the regcache */
							rc = put_reg_cache_msg_buf(&regcache, request);
							if (rc != UGNIDEV_OK)
								return rc;
						}

						/* Remove this recv request from the posted list */
						rc = remove_req(&posted_recv_req_list, request, false);
						if (rc != UGNIDEV_OK)
							return rc;
						/* Append this recv request to the completed list */
						append_req(&compl_recv_req_list, request);					
					}

					/* Set this recv request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
				}break;
				case UGNIDEV_MSG_RNDZV_PUT_INIT:
				{
					/* Prepare control message to end this transaction in the receiver side */
					request->msg_header.type = UGNIDEV_MSG_RNDZV_PUT_END;

					LOG_DEBUG("Send ctrl msg: send_req 0x%x, recv_req 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req);

					/* Send control message through FMA SMSG */
					rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
					if (rc != UGNIDEV_OK)
						return rc;

					/* Set this send request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
					/* Put the message buffer back to the regcache */
					rc = put_reg_cache_msg_buf(&regcache, request);
					if (rc != UGNIDEV_OK)
						return rc;
				}break;
				case UGNIDEV_MSG_RNDZV_GET_INIT:
				{
					/* Prepare control message to end this transaction in the send side */
					request->msg_header.type = UGNIDEV_MSG_RNDZV_GET_END;

					LOG_DEBUG("Send ctrl msg: send_req 0x%x, recv_req 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req);

					/* Send control message through FMA SMSG */
					rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
					if (rc != UGNIDEV_OK)
						return rc;

					/* Remove this recv request from the posted list */
					rc = remove_req(&posted_recv_req_list, request, false);
					if (rc != UGNIDEV_OK)
						return rc;

					/* Append this recv request to the completed list */
					append_req(&compl_recv_req_list, request);
					/* Set this recv request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
					/* Put the message buffer back to the regcache */
					rc = put_reg_cache_msg_buf(&regcache, request);
					if (rc != UGNIDEV_OK)
						return rc;
				}break;
				default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(request->msg_header.type), request->msg_header.type);
			}
		}break;
		case GNI_CQ_EVENT_TYPE_SMSG:
		{
			/*
			 * User data component:
			 * If the transaction was successful, contains the message ID for that SMSG/MSGQ transaction.
			 * If the transaction failed, contains the data value from the associated local endpoint. This 
			 * value defaults to the instance ID of receiver's CDM, but can be changed per endpoint through 
			 * the GNI_EpSetEventData interface.
			 */

			/* Get this SMSG message */
			request = (struct ugnidev_req*) ptr_array_get_and_free_item(&smsg_pending_list, GNI_CQ_GET_MSG_ID(event_data));

			LOG_DEBUG("Local CQ: event type SMSG, msg_type %s", get_msg_type_str(request->msg_header.type));
			print_req(request);

			switch (request->msg_header.type)
			{
				/* An EAGER message using FMA SMSG has been completed */
				case UGNIDEV_MSG_EAGER_FMA_SMSG:
				{			
					/* Set this send request as completed */
					request->state = UGNIDEV_REQ_STATE_COMPLETED;
					/* This send request can be removed */
					request->remove = true;
				}break;

				/* A control message has been completed */
				case UGNIDEV_MSG_EAGER_PUT_INIT:
				case UGNIDEV_MSG_EAGER_GET_INIT:
				case UGNIDEV_MSG_EAGER_PUT_CTS:
				case UGNIDEV_MSG_EAGER_PUT_RTR:
				case UGNIDEV_MSG_RNDZV_PUT_INIT:
				case UGNIDEV_MSG_RNDZV_GET_INIT:
				case UGNIDEV_MSG_RNDZV_PUT_CTS:
				case UGNIDEV_MSG_RNDZV_PUT_RTR: break;

				case UGNIDEV_MSG_EAGER_PUT_END:
				case UGNIDEV_MSG_EAGER_GET_END:
				case UGNIDEV_MSG_RNDZV_PUT_END:
				case UGNIDEV_MSG_RNDZV_GET_END:
				{
					/* This request can be finished */
					rc = finish_req(request);
					if (rc != UGNIDEV_OK)
						return rc;
				}break;
				default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(request->msg_header.type), request->msg_header.type);
			}
		}break;
		default: ERROR(UGNIDEV_ERR_INTERNAL, "Local CQ: got unknown event type %lu, inst_id %u, msg_id %u", GNI_CQ_GET_TYPE(event_data), GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));
	}

	LOG_TRACE("Local CQ: exit");

	return UGNIDEV_OK;
}

ugnidev_error_t ugnidev_process_dst_cq(gni_cq_handle_t dst_cq)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	gni_cq_entry_t event_data;
	ugnidev_endpoint_t *ep;
	uint32_t peer_rank;

	rc_gni = GNI_CqGetEvent(dst_cq, &event_data);

	if (rc_gni == GNI_RC_NOT_DONE)
		return UGNIDEV_OK;

	if (rc_gni != GNI_RC_SUCCESS || GNI_CQ_OVERRUN(event_data))
		/* An error occurred getting the event */
		return get_cq_err(dst_cq, event_data, rc_gni, true);

	/*
 	* The user data component in a receive CQ entry defaults to the instance ID of the
 	* sender's CDM, regardless of the transaction type or result; it can be extracted using
 	* GNI_CQ_GET_REM_INST_ID(). This value can be changed per endpoint through
 	* the EpSetEventData() interface.
 	*/
	LOG_DEBUG("Destination CQ: got event inst_id %u, msg_id %u", GNI_CQ_GET_INST_ID(event_data), GNI_CQ_GET_MSG_ID(event_data));

	/* Obtain the rank of the remote peer */
	peer_rank = GNI_CQ_GET_INST_ID(event_data);
	ep = &peer_endpoints[peer_rank];

	if (ep->state != UGNIDEV_EP_STATE_CONNECTED)
	{
		/* 
	 	* Due to the nature of datagrams we may get a smsg completion before
	 	* we get mailbox info from the peer.
	 	*/
		LOG_WARN("Destination CQ: event occurred on an unconnected endpoint!");
		return UGNIDEV_OK;
	}

	/* Process the FMA SMSG of the corresponding endpoint */
	rc = ugnidev_process_smsg(ep, true);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_TRACE("Destination CQ: exit");

	return UGNIDEV_OK;
}

static inline ugnidev_error_t ugnidev_process_smsg_wait_list(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	int i;
	uint32_t num;

	if(request != NULL)
	{
		if(request->ep == NULL || request->ep->peer_rank == my_rank)
			return UGNIDEV_OK;

		num = get_list_size(&request->ep->smsg_wait_list);

		if(num != 0)
		{
			LOG_TRACE("Endpoint %u has %u SMSG messages in the waiting list", request->ep->peer_rank, num);

			rc = fma_smsg_progress_send_wait_list(request->ep);
			if (rc != UGNIDEV_OK)
				return rc;
		}

		return UGNIDEV_OK;
	}

	for(i = 0; i<num_ranks; i++)
	{
		if(my_rank == i)
			continue;

		num = get_list_size(&peer_endpoints[i].smsg_wait_list);

		if(num != 0)
		{
			LOG_TRACE("Endpoint %u has %u SMSG messages in the waiting list", i, num);

			rc = fma_smsg_progress_send_wait_list(&peer_endpoints[i]);
			if (rc != UGNIDEV_OK)
				return rc;
		}
	}

	return UGNIDEV_OK;
}

static inline ugnidev_error_t ugnidev_process_rdma_wait_list()
{
	ugnidev_error_t rc;
	int i;
	uint32_t num;

	num = get_list_size(&rdma_wait_list);

	if(num != 0)
	{
		LOG_TRACE("There are %u RDMA messages in the waiting list", num);

		rc = rdma_progress_wait_list();
		if (rc != UGNIDEV_OK)
			return rc;
	}

	return UGNIDEV_OK;
}

ugnidev_error_t ugnidev_progress(struct ugnidev_req *request, gni_cq_handle_t local_cq, gni_cq_handle_t dst_cq)
{
	ugnidev_error_t rc;

	rc = ugnidev_process_smsg_wait_list(request);
	if (rc != UGNIDEV_OK)
		return rc;
	
	rc = ugnidev_process_rdma_wait_list();
	if (rc != UGNIDEV_OK)
		return rc;

	rc = ugnidev_process_local_cq(local_cq);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = ugnidev_process_dst_cq(dst_cq);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

