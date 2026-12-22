
#include "ugnidev_fma_smsg.h"

uint32_t	 fma_smsg_msg_limit;
uint32_t 	 fma_smsg_mailbox_size;
uint32_t 	 fma_smsg_max_retrans;
uint32_t 	 fma_smsg_mbox_maxcredit;
void		 *mboxes = NULL;
size_t		 mboxes_size;
gni_mem_handle_t mboxes_mem_hndl;

extern ugnidev_ptr_array_t smsg_pending_list;


ugnidev_error_t fma_smsg_setup(ugnidev_nic_t *nic, uint32_t num_ranks, uint32_t *fma_smsg_max_msg_size)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	gni_smsg_attr_t smsg_attrib;

	fma_smsg_msg_limit = check_env_uint32_var(UGNIDEV_FMA_SMSG_MSG_SIZE_VAR_NAME, UGNIDEV_FMA_SMSG_MSG_SIZE, UGNIDEV_FMA_SMSG_MIN_MSG_SIZE, UGNIDEV_FMA_SMSG_MAX_MSG_SIZE-MSG_HEADER_SIZE);

	if (num_ranks <= 128)
		fma_smsg_msg_limit = fma_smsg_msg_limit;
	else if (num_ranks <= 512)
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 8192)? 8192 : fma_smsg_msg_limit;
	else if (num_ranks <= 1024)
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 4096)? 4096 : fma_smsg_msg_limit;
	else if (num_ranks <= 8192)
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 2048)? 2048 : fma_smsg_msg_limit;
	else if (num_ranks <= 16384)
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 1024)? 1024 : fma_smsg_msg_limit;
	else if (num_ranks <= 131072)
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 512)? 512 : fma_smsg_msg_limit;
	else
		fma_smsg_msg_limit = (fma_smsg_msg_limit > 256)? 256 : fma_smsg_msg_limit;

	fma_smsg_msg_limit = fma_smsg_msg_limit + MSG_HEADER_SIZE;

	/* Maximum user data size is FMA SMSG limit minus the size of the message header */
	*fma_smsg_max_msg_size = fma_smsg_msg_limit - MSG_HEADER_SIZE;

	/* Calculate the mailbox size */

	/* 
	 * From gni_pub.h:
	 * The type of short message buffering method to use. On Aries systems, must be 
	 * set to GNI_SMSG_TYPE_MBOX_AUTO_RETRANSMIT. On Gemini systems, this member uses 
	 * the following message types:
	 * 	- GNI_SMSG_TYPE_MBOX (Deprecated on Aries systems)
	 * 	- GNI_SMSG_TYPE_MBOX_AUTO_RETRANSMIT supports automatic retransmission of short 
	 *	  messages by the GNI library in the event of transient network faults.
	 */
	smsg_attrib.msg_type       = GNI_SMSG_TYPE_MBOX_AUTO_RETRANSMIT;

	/* The maximum size of the short message which can be received for this endpoint */
	smsg_attrib.msg_maxsize    = fma_smsg_msg_limit;

	/* The maximum number of messages that can be buffered in the message buffer at one time */
	smsg_attrib.mbox_maxcredit = fma_smsg_mbox_maxcredit = check_env_uint32_var(UGNIDEV_FMA_SMSG_CREDITS_VAR_NAME, UGNIDEV_FMA_SMSG_CREDITS, UGNIDEV_FMA_SMSG_MIN_CREDITS, UGNIDEV_FMA_SMSG_MAX_CREDITS);

	rc_gni = GNI_SmsgBufferSizeNeeded(&smsg_attrib, &fma_smsg_mailbox_size);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgBufferSizeNeeded returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	/* Make sure that the mailbox size will be on a cache line */
	fma_smsg_mailbox_size = ((fma_smsg_mailbox_size + UGNIDEV_CACHELINE_SIZE - 1) / UGNIDEV_CACHELINE_SIZE) * UGNIDEV_CACHELINE_SIZE;

	/* Total bytes needed for all the mailboxes */	
	mboxes_size = num_ranks*fma_smsg_mailbox_size;

	/* Configure SMSG maximum retransmit count */
	fma_smsg_max_retrans = check_env_uint32_var(UGNIDEV_FMA_SMSG_RETRANS_COUNT_VAR_NAME, UGNIDEV_FMA_SMSG_RETRANS_COUNT, UGNIDEV_FMA_SMSG_MIN_RETRANS_COUNT, UGNIDEV_FMA_SMSG_MAX_RETRANS_COUNT);

	rc_gni = GNI_SmsgSetMaxRetrans(nic->gni_nic_handle, fma_smsg_max_retrans);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgSetMaxRetrans returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_INFO("FMA SMSG: msg_maxsize %u, fma_smsg_max_msg_size %u, mbox_maxcredit %u, mbox_size %u (total %uK), max_retrans %u", smsg_attrib.msg_maxsize, *fma_smsg_max_msg_size, fma_smsg_mbox_maxcredit, fma_smsg_mailbox_size, mboxes_size/1024, fma_smsg_max_retrans);

	return UGNIDEV_OK;
}

ugnidev_error_t fma_smsg_alloc_mboxes(ugnidev_nic_t *nic, ugnidev_endpoint_t *endpoints, uint32_t num_ranks, gni_cq_handle_t dst_cq_handle)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	int i;

	/* Error check */
	if(nic == NULL || endpoints == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Allocate the memory to contain all the mailboxes */
	mboxes = (void*)malloc(mboxes_size);
	if(mboxes == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	/* Register the memory associated for the mailbox with the NIC */
	rc = register_mem(nic->gni_nic_handle, mboxes, mboxes_size, dst_cq_handle, GNI_MEM_READWRITE, &mboxes_mem_hndl);
	if (rc != UGNIDEV_OK)
		return rc;

	/* The uGNI spec requires to zero the SMSG buffer before calling SmsgInit */
	memset((char*) mboxes, 0, mboxes_size);

	/* Setup SMSG attributtes for each endpoint */
	for(i = 0; i<num_ranks; i++)
	{
		if(my_rank == i)
			continue;

		endpoints[i].local_fma_smsg_attr.msg_type	= GNI_SMSG_TYPE_MBOX_AUTO_RETRANSMIT;
		endpoints[i].local_fma_smsg_attr.mem_hndl	= mboxes_mem_hndl;
		endpoints[i].local_fma_smsg_attr.msg_buffer 	= mboxes;
		endpoints[i].local_fma_smsg_attr.buff_size	= fma_smsg_mailbox_size;
		endpoints[i].local_fma_smsg_attr.mbox_offset	= fma_smsg_mailbox_size * i;
		endpoints[i].local_fma_smsg_attr.mbox_maxcredit	= fma_smsg_mbox_maxcredit;
		endpoints[i].local_fma_smsg_attr.msg_maxsize	= fma_smsg_msg_limit;

		LOG_TRACE("Local FMA SMSG attributes for rank %u: msg_type = %d, msg_buffer = %p, buff_size = %d, mbox_offset = %d, mbox_maxcredit = %d, msg_maxsize = %d", endpoints[i].peer_rank, endpoints[i].local_fma_smsg_attr.msg_type, endpoints[i].local_fma_smsg_attr.msg_buffer, endpoints[i].local_fma_smsg_attr.buff_size, endpoints[i].local_fma_smsg_attr.mbox_offset, endpoints[i].local_fma_smsg_attr.mbox_maxcredit, endpoints[i].local_fma_smsg_attr.msg_maxsize);
	}

	LOG_DEBUG("SMSG mailboxes have been allocated");

	return UGNIDEV_OK;
}

ugnidev_error_t fma_smsg_dealloc_mboxes(ugnidev_nic_t *nic)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	int i;

	/* Error check */
	if(nic == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Deregister the memory associated for the mailboxes with the NIC */
	rc = deregister_mem(nic->gni_nic_handle, &mboxes_mem_hndl);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Free the memory for the mailboxes */
	free(mboxes);

	LOG_TRACE("SMSG mailboxes have been deallocated");

	return UGNIDEV_OK;

}

ugnidev_error_t fma_smsg_init(ugnidev_endpoint_t *ep)
{
	gni_return_t rc_gni;

	/* Configure the FMA SMSG protocol */
	rc_gni = GNI_SmsgInit(ep->gni_ep_handle, &ep->local_fma_smsg_attr, &ep->peer_fma_smsg_attr);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgInit returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_TRACE("FMA SMSG protocol for rank %u has been configured successfully", ep->peer_rank);

	return UGNIDEV_OK;
}

static inline ugnidev_error_t fma_smsg_inner_send(void *data, uint32_t len, struct ugnidev_req *request)
{
	gni_return_t rc_gni;
	ugnidev_error_t rc;
	uint32_t index;

	/* Add this SMSG message into the pending list */
	rc = ptr_array_add_item(&smsg_pending_list, (void*)request, &index);
	if (rc != UGNIDEV_OK)
		return rc;

	rc_gni = GNI_SmsgSendWTag(request->ep->gni_ep_handle, &request->msg_header, MSG_HEADER_SIZE, data, len, 
					index, request->msg_header.type);

	LOG_TRACE("SmsgSendWTag done: peer_rank %u, msg_type %s, msg_len %u (msg_id %u)", request->ep->peer_rank, get_msg_type_str(request->msg_header.type), len, index);

	if (rc_gni == GNI_RC_SUCCESS)
		return UGNIDEV_OK;

	if (rc_gni == GNI_RC_NOT_DONE)
	{
		/* Remove this SMSG message from the pending list */
		rc = ptr_array_free_item(&smsg_pending_list, index);
		if (rc != UGNIDEV_OK)
			return rc;

		return UGNIDEV_ERR_OUT_OF_RESOURCE;
	}

	ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgSendWTag returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
}

ugnidev_error_t fma_smsg_progress_send_wait_list(ugnidev_endpoint_t *ep)
{
	ugnidev_error_t rc;
	ugnidev_list_item_t *current = NULL, *temp = NULL;
	struct ugnidev_req *request = NULL;

	current = ep->smsg_wait_list.first;

	while(current != NULL)
	{
		LOG_TRACE("Processing waiting list: SMSG message 0x%x->0x%x", current, current->item);

		request = (struct ugnidev_req*) current->item;
		print_req(request);

		/* Is this SMSG an EAGER or a control message? */
		if(request->msg_header.type == UGNIDEV_MSG_EAGER_FMA_SMSG)
			rc = fma_smsg_inner_send(request->buf_addr, request->buf_len, request);
		else
			rc = fma_smsg_inner_send(&request->ctrl_msg, CTRL_MSG_SIZE, request);

		if (rc != UGNIDEV_OK && rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
			return rc;

		if(rc == UGNIDEV_ERR_OUT_OF_RESOURCE)
			break;

		temp = current->next;

		/* Remove this SMSG message from the waiting list */
		rc = remove_item(&ep->smsg_wait_list, current->item);
		if (rc != UGNIDEV_OK)
			return rc;

		current = temp;
	}

	return UGNIDEV_OK;
}

ugnidev_error_t fma_smsg_send(void *data, uint32_t len, struct ugnidev_req *request)
{
	gni_return_t rc_gni;
	ugnidev_error_t rc;
	uint32_t index;

	/* Add this SMSG message into the pending list */
	rc = ptr_array_add_item(&smsg_pending_list, (void*)request, &index);
	if (rc != UGNIDEV_OK)
		return rc;

	rc_gni = GNI_SmsgSendWTag(request->ep->gni_ep_handle, &request->msg_header, MSG_HEADER_SIZE, data, len, 
					index, request->msg_header.type);

	LOG_TRACE("SmsgSendWTag done: peer_rank %u, msg_type %s, msg_len %u (msg_id %u)", request->ep->peer_rank, get_msg_type_str(request->msg_header.type), len, index);

	if (rc_gni == GNI_RC_SUCCESS)
		return UGNIDEV_OK;

	if (rc_gni == GNI_RC_NOT_DONE)
	{
		LOG_WARN("Out of credits while sending to rank %u", request->ep->peer_rank);

		/* Remove this SMSG message from the pending list */
		rc = ptr_array_free_item(&smsg_pending_list, index);
		if (rc != UGNIDEV_OK)
			return rc;

		/* Append this SMSG message to the wait list */
		append_item(&request->ep->smsg_wait_list, (void*)request);

		return UGNIDEV_OK;
	}

	ERROR(UGNIDEV_ERR_GNI, "GNI_SmsgSendWTag returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
}

