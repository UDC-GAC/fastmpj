
#include "ugnidev_rdma.h"


uint32_t fma_dm_max_msg_size;		/* Maximum message size that can be sent using FMA DM (i.e., threshold for switching from using FMA DM to BTE) */
uint32_t rdma_get_max_msg_size;		/* Maximum message size that can be sent using RDMA GET (i.e., threshold for switching from using RDMA GET to RDMA PUT) */

extern ugnidev_list_t 		rdma_wait_list;
extern ugnidev_msg_buf_pool_t	eager_send_pool;
extern ugnidev_msg_buf_pool_t	eager_recv_pool;
extern ugnidev_reg_cache_t 	regcache;

/*
 * FMA DM and BTE alignment restrictions for PUT/GET operations:
 *
 * PUTs have no alignment restrictions.
 * 
 * On Gemini systems, GETs require 4-byte alignment for local address, remote 
 * address, and the length (so, length must be a multiple of 4).
 *
 * Aries systems differ in that GETs do not require a 4-byte aligned local address.
 *
 */
ugnidev_error_t rdma_get_threshold(uint32_t *rdma_threshold)
{
	fma_dm_max_msg_size = check_env_uint32_var(UGNIDEV_RDMA_THRESHOLD_VAR_NAME, UGNIDEV_RDMA_THRESHOLD, UGNIDEV_RDMA_THRESHOLD_MIN, UGNIDEV_RDMA_THRESHOLD_MAX);

	*rdma_threshold = fma_dm_max_msg_size;

	rdma_get_max_msg_size = check_env_uint32_var(UGNIDEV_RDMA_GET_THRESHOLD_VAR_NAME, UGNIDEV_RDMA_GET_THRESHOLD, UGNIDEV_RDMA_GET_THRESHOLD_MIN, UGNIDEV_RDMA_GET_THRESHOLD_MAX);

	LOG_INFO("fma_dm_max_msg_size %u, rdma_get_max_msg_size %u", fma_dm_max_msg_size, rdma_get_max_msg_size);

	return UGNIDEV_OK;
}

bool use_rdma_get(void *addr, uint32_t len)
{
	bool result = true;

	if(is_aligned(addr, 4) == false)
		result = false;

	if(is_multiple(len, 4) == false)
		result = false;

	return result;
}

ugnidev_msg_type_t rdma_eager_msg_type(uint32_t len)
{
	// GET or PUT? Check message size and alignment restrictions for GET
	ugnidev_msg_type_t msg_type = UGNIDEV_MSG_EAGER_PUT_INIT;

	if(len <= rdma_get_max_msg_size && is_multiple(len, 4) == true)
		msg_type = UGNIDEV_MSG_EAGER_GET_INIT;

	LOG_TRACE("EAGER msg type for len %u: %s", len, get_msg_type_str(msg_type));

	return msg_type;
}

ugnidev_msg_type_t rdma_rndzv_msg_type(void *addr, uint32_t len)
{
	// GET or PUT? Check message size and alignment restrictions for GET
	ugnidev_msg_type_t msg_type = UGNIDEV_MSG_RNDZV_PUT_INIT;

	if(len <= rdma_get_max_msg_size && use_rdma_get(addr, len) == true)
		msg_type = UGNIDEV_MSG_RNDZV_GET_INIT;

	LOG_TRACE("RNDZV msg type for addr 0x%x, len %u: %s", addr, len, get_msg_type_str(msg_type));

	return msg_type;

}

ugnidev_error_t rdma_eager_get_init(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Copy the user data to the message buffer */
	memcpy(request->msg_buf->buf_addr, request->buf_addr, request->buf_len);
	/* Set this send request as completed */
	request->state = UGNIDEV_REQ_STATE_COMPLETED;

	/* Prepare the content of the control message */
	request->ctrl_msg.send_req = (uint64_t) request;
       	request->ctrl_msg.buf_addr = (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;

	LOG_DEBUG("RDMA EAGER init (%s): send_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", get_msg_type_str(request->msg_header.type), request->ctrl_msg.send_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_eager_put_init(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if(request->msg_buf != NULL)
	{
		/* Copy the user data to the message buffer */
		memcpy(request->msg_buf->buf_addr, request->buf_addr, request->buf_len);
		/* Set this send request as completed */
		request->state = UGNIDEV_REQ_STATE_COMPLETED;
	}

	/* Prepare the content of the control message */
	request->ctrl_msg.send_req = (uint64_t) request;

	LOG_DEBUG("RDMA EAGER init (%s): send_req 0x%x", get_msg_type_str(request->msg_header.type), request->ctrl_msg.send_req);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_eager_put_cts(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->msg_header.type = UGNIDEV_MSG_EAGER_PUT_CTS;
	request->ctrl_msg.buf_addr =  (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;
	
	LOG_DEBUG("RDMA EAGER PUT CTS: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_eager_put_rtr(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->msg_header.type = UGNIDEV_MSG_EAGER_PUT_RTR;
	request->ctrl_msg.buf_addr =  (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;
	
	LOG_DEBUG("RDMA EAGER PUT RTR: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_rndzv_recv(struct ugnidev_req *request)
{
	ugnidev_error_t rc;

	/* Error check */
	if(request == NULL || request->buf_addr == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if(request->msg_header.type == UGNIDEV_MSG_RNDZV_GET_INIT)
	{
		if(rdma_rndzv_msg_type(request->buf_addr, request->buf_len) != UGNIDEV_MSG_RNDZV_GET_INIT)
		{
			/* Fallback to RDMA PUT: send control message MSG_RNDZV_PUT_RTR */
			rc = rdma_rndzv_put_rtr(request);
			if (rc != UGNIDEV_OK)
				return rc;
		}
		else
		{
			/* Post RDMA GET */
			rc = post_rdma_get(request);
			if (rc != UGNIDEV_OK)
				return rc;
		}
	}
	else
	{
		/* Send control message: MSG_RNDZV_PUT_CTS */
		rc = rdma_rndzv_put_cts(request);
		if (rc != UGNIDEV_OK)
			return rc;
	}

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_rndzv_get_init(struct ugnidev_req *request)
{
	ugnidev_error_t rc;

	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->ctrl_msg.send_req = (uint64_t) request;
       	request->ctrl_msg.buf_addr = (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;

	LOG_DEBUG("RDMA RNDZV init (%s): send_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", get_msg_type_str(request->msg_header.type), request->ctrl_msg.send_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_rndzv_put_init(struct ugnidev_req *request)
{
	ugnidev_error_t rc;

	/* Error check */
	if(request == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->ctrl_msg.send_req = (uint64_t) request;

	LOG_DEBUG("RDMA RNDZV init (%s): send_req 0x%x", get_msg_type_str(request->msg_header.type), request->ctrl_msg.send_req);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_rndzv_put_cts(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->msg_header.type = UGNIDEV_MSG_RNDZV_PUT_CTS;
	request->ctrl_msg.buf_addr =  (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;
	
	LOG_DEBUG("RDMA RNDZV PUT CTS: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_rndzv_put_rtr(struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	
	/* Error check */
	if(request == NULL || request->msg_buf == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Prepare the content of the control message */
	request->msg_header.type = UGNIDEV_MSG_RNDZV_PUT_RTR;
	request->ctrl_msg.buf_addr =  (uint64_t) request->msg_buf->buf_addr;
	request->ctrl_msg.mem_handle = request->msg_buf->mem_handle;
	
	LOG_DEBUG("RDMA RNDZV PUT RTR: send_req 0x%x, recv_req 0x%x, buf_addr 0x%x, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", request->ctrl_msg.send_req, request->ctrl_msg.recv_req, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2);

	/* Send control message through FMA SMSG */
	rc = fma_smsg_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t post_rdma_get(struct ugnidev_req *request)
{
	gni_return_t rc_gni;

	request->post_desc.post_id = request->ctrl_msg.recv_req;
	request->post_desc.cq_mode = GNI_CQMODE_GLOBAL_EVENT;
	request->post_desc.dlvr_mode = GNI_DLVMODE_PERFORMANCE;
	request->post_desc.local_addr = (uint64_t) request->msg_buf->buf_addr;
	request->post_desc.local_mem_hndl = request->msg_buf->mem_handle;
	request->post_desc.remote_addr = request->ctrl_msg.buf_addr;
	request->post_desc.remote_mem_hndl = request->ctrl_msg.mem_handle;
	request->post_desc.length = (uint64_t) request->msg_header.len;

	// FMA DM or BTE? Check message size
	if(request->msg_header.len <= fma_dm_max_msg_size)
	{
		LOG_DEBUG("RDMA GET (FMA): dst_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), src_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), len %u, post_id 0x%x", request->msg_buf->buf_addr, request->msg_buf->mem_handle.qword1, request->msg_buf->mem_handle.qword2, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2, request->msg_header.len, request->ctrl_msg.recv_req);

		request->post_desc.type = GNI_POST_FMA_GET;

		// Post the descriptor
		rc_gni = GNI_PostFma(request->ep->gni_ep_handle, &request->post_desc);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_PostFma returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	}
	else
	{
		LOG_DEBUG("RDMA GET (BTE): dst_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), src_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), len %u, post_id 0x%x", request->msg_buf->buf_addr, request->msg_buf->mem_handle.qword1, request->msg_buf->mem_handle.qword2, request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2, request->msg_header.len, request->ctrl_msg.recv_req);

		request->post_desc.type = GNI_POST_RDMA_GET;
		request->post_desc.rdma_mode = 0;
		request->post_desc.src_cq_hndl = request->ep->nic->gni_local_cq_handle;

		// Post the descriptor
		rc_gni = GNI_PostRdma(request->ep->gni_ep_handle, &request->post_desc);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_PostRdma returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	}

	return UGNIDEV_OK;
}

ugnidev_error_t post_rdma_put(struct ugnidev_req *request)
{
	gni_return_t rc_gni;

	request->post_desc.post_id = request->ctrl_msg.send_req;
	request->post_desc.cq_mode = GNI_CQMODE_GLOBAL_EVENT;
	request->post_desc.dlvr_mode = GNI_DLVMODE_PERFORMANCE;
	request->post_desc.local_addr = (uint64_t) request->msg_buf->buf_addr;
	request->post_desc.local_mem_hndl = request->msg_buf->mem_handle;
	request->post_desc.remote_addr = request->ctrl_msg.buf_addr;
	request->post_desc.remote_mem_hndl = request->ctrl_msg.mem_handle;
	request->post_desc.length = (uint64_t) request->buf_len;

	// FMA DM or BTE? Check message size
	if(request->msg_header.len <= fma_dm_max_msg_size)
	{
		LOG_DEBUG("RDMA PUT (FMA): dst_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), src_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), len %u, post_id 0x%x", request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2, request->msg_buf->buf_addr, request->msg_buf->mem_handle.qword1, request->msg_buf->mem_handle.qword2, request->buf_len, request->ctrl_msg.send_req);

		request->post_desc.type = GNI_POST_FMA_PUT;

		// Post the descriptor
		rc_gni = GNI_PostFma(request->ep->gni_ep_handle, &request->post_desc);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_PostFma returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	}
	else
	{
		LOG_DEBUG("RDMA PUT (BTE): dst_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), src_addr 0x%x (mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x), len %u, post_id 0x%x", request->ctrl_msg.buf_addr, request->ctrl_msg.mem_handle.qword1, request->ctrl_msg.mem_handle.qword2, request->msg_buf->buf_addr, request->msg_buf->mem_handle.qword1, request->msg_buf->mem_handle.qword2, request->buf_len, request->ctrl_msg.send_req);

		request->post_desc.type = GNI_POST_RDMA_PUT;
		request->post_desc.rdma_mode = 0;
		request->post_desc.src_cq_hndl = request->ep->nic->gni_local_cq_handle;

		// Post the descriptor
		rc_gni = GNI_PostRdma(request->ep->gni_ep_handle, &request->post_desc);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_PostRdma returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	}

	return UGNIDEV_OK;
}

ugnidev_error_t rdma_progress_wait_list()
{
	ugnidev_error_t rc;
	ugnidev_list_item_t *current = NULL, *temp = NULL;
	struct ugnidev_req *request = NULL;
	bool remove;

	current = rdma_wait_list.first;

	while(current != NULL)
	{
		LOG_TRACE("Processing waiting list: RDMA message 0x%x->0x%x", current, current->item);

		request = (struct ugnidev_req*) current->item;
		remove = false;
		print_req(request);

		switch(request->msg_header.type)
		{
			case UGNIDEV_MSG_EAGER_PUT_INIT:
			case UGNIDEV_MSG_EAGER_GET_INIT:
			{
				switch(request->type)
				{
					case UGNIDEV_REQ_SEND:
					{
						/* Get a message buffer from the EAGER pool */
						request->msg_buf = get_msg_buf(&eager_send_pool);

						if(request->msg_buf == NULL)
						{
							rc = get_reg_cache_msg_buf(&regcache, request);
							if (rc != UGNIDEV_OK && rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
								return rc;

							if (rc == UGNIDEV_ERR_OUT_OF_RESOURCE)
								break;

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

						/* Post RDMA PUT */
						rc = post_rdma_put(request);
					}break;
					case UGNIDEV_REQ_RECV:
					{
						/* Get a message buffer from the EAGER pool */
						request->msg_buf = get_msg_buf(&eager_recv_pool);

						if(request->msg_buf == NULL)
						{
							if(request->state != UGNIDEV_REQ_STATE_MATCHED)
								break;

							rc = get_reg_cache_msg_buf(&regcache, request);
							if (rc != UGNIDEV_OK && rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
								return rc;

							if (rc == UGNIDEV_ERR_OUT_OF_RESOURCE)
								break;
						}

						if(request->msg_header.type == UGNIDEV_MSG_EAGER_GET_INIT)
						{
							if(request->msg_buf->from_pool == true || use_rdma_get(request->msg_buf->buf_addr, request->msg_buf->buf_len) == true)
								/* Post RDMA GET */
								rc = post_rdma_get(request);
							else
								/* Fallback to RDMA PUT: send control message MSG_EAGER_PUT_RTR */
								rc = rdma_eager_put_rtr(request);
						}
						else
							/* Send control message: MSG_EAGER_PUT_CTS */
							rc = rdma_eager_put_cts(request);
					}break;
					default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request type: %s", get_req_type_str(request->type));
				}

				if(request->msg_buf == NULL)
					break;

				if (rc != UGNIDEV_OK)
					return rc;

				remove = true;
			}break;

			case UGNIDEV_MSG_RNDZV_GET_INIT:
			case UGNIDEV_MSG_RNDZV_PUT_INIT:
			{
				rc = get_reg_cache_msg_buf(&regcache, request);
				if (rc != UGNIDEV_OK && rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
					return rc;

				if (rc == UGNIDEV_ERR_OUT_OF_RESOURCE)
					break;

				switch(request->type)
				{
					case UGNIDEV_REQ_SEND: rc = post_rdma_put(request);break;
					case UGNIDEV_REQ_RECV: rc = rdma_rndzv_recv(request);break;
					default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request type: %s", get_req_type_str(request->type));
				}

				if (rc != UGNIDEV_OK)
					return rc;

				remove = true;
			}break;
			default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(request->msg_header.type), request->msg_header.type);
		}

		temp = current->next;

		if(remove == true)
		{
			/* Remove this RDMA message from the waiting list */
			rc = remove_item(&rdma_wait_list, current->item);
			if (rc != UGNIDEV_OK)
				return rc;
		}

		current = temp;
	}

	return UGNIDEV_OK;
}

