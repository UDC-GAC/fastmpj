
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <gni_pub.h>
#include "ugnidev.h"
#include "ugnidev_fma_smsg.h"
#include "ugnidev_rdma.h"
#include "ugnidev_self.h"
#include "ugnidev_ep.h"
#include "ugnidev_req.h"
#include "ugnidev_req_list.h"
#include "ugnidev_list.h"
#include "ugnidev_msg_buf_pool.h"
#include "ugnidev_reg_cache.h"
#include "ugnidev_ptr_array.h"
#include "ugnidev_util.h"
#include "ugnidev_debug.h"


uint32_t 		my_rank = 0;		/* My rank id */
uint32_t 		num_ranks = 1;		/* Number of ranks */
ugnidev_log_level_t 	debug_level;		/* DEBUG level */
FILE 			*debug_stream = NULL;	/* DEBUG stream */
FILE 			*error_stream = NULL;	/* ERROR stream */
ugnidev_nic_t 		nic;			/* GNI NIC device */
gni_nic_device_t 	nic_dev_type;		/* GNI NIC device type */
ugnidev_endpoint_t	*peer_endpoints = NULL;	/* Endpoint handles of the remote peers */
gni_cdm_handle_t 	cdm_handle;		/* Handle for the communication domain */
gni_cq_handle_t 	local_cq_handle;	/* Local CQ for local FMA (SMSG/DM) and BTE completion events */
gni_cq_handle_t 	dst_cq_handle;		/* Destination CQ for remote FMA SMSG completion events */
uint32_t 		fma_smsg_max_msg_size;	/* Maximum message size that can be sent using FMA SMSG */
uint32_t 		rdma_threshold;		/* Threshold for switching from using FMA DM to BTE for RDMA-based data transfers (PUT/GET) */
uint32_t 		eager_threshold;	/* Threshold for switching from the EAGER protocol to the RENDEZVOUS protocol */
ugnidev_msg_buf_pool_t	eager_send_pool;	/* Shared pool of pre-registered buffers for send operations */
ugnidev_msg_buf_pool_t	eager_recv_pool;	/* Shared pool of pre-registered buffers for recv operations */
ugnidev_msg_buf_pool_t	unexp_shared_pool;	/* Shared pool of non-registered buffers for unexpected EAGER messages */
ugnidev_req_list_t	send_req_list;		/* List of posted send requests */
ugnidev_req_list_t	posted_recv_req_list;	/* List of preposted (expected) recv requests */
ugnidev_req_list_t	unexp_recv_req_list;	/* List of unexpected recv requests */
ugnidev_req_list_t	compl_recv_req_list;	/* List of completed recv requests */
ugnidev_ptr_array_t	smsg_pending_list;	/* List of pending SMSG messages (not completed) */
ugnidev_list_t		rdma_wait_list;		/* Wait list of RDMA descriptors to post */
ugnidev_reg_cache_t	regcache;		/* Cache of registered message buffers */


ugnidev_error_t UGNIDEV_Init(uint32_t rank, uint32_t nranks, uint32_t local_nranks, const char *hostfile)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	gni_version_info_t gni_version;
	uint32_t cookie = 0;
	uint8_t ptag = 0;
	int modes = 0;
	int i, nconnected = 0;
	uint32_t num_eager_bufs;
	uint32_t eager_pool_size;
	uint32_t unexp_pool_size;
	int32_t	mem_reg_max;
	bool use_regcache;
	int32_t regcache_max_nbuf;

	/* Default DEBUG level */
	debug_level = UGNIDEV_LOG_LEVEL_WARN;
	/* Default DEBUG and ERROR streams */
	debug_stream = error_stream = stderr;

	LOG_TRACE("Enter: rank %u, nranks %u, local_nranks %u, hostfile %s", rank, nranks, local_nranks, hostfile);

	/* Error check */
	if(nranks == 0 || local_nranks == 0 || hostfile == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");
	
	my_rank = rank;
	num_ranks = nranks;

	/* Get the version information of the uGNI and kGNI libraries */
	rc_gni = GNI_GetVersionInformation(&gni_version);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_GetVersionInformation returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	/* Get the NIC type of the GNI device on the running system */
	rc_gni = GNI_GetDeviceType(&nic_dev_type);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_GetDeviceType returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_TRACE("Using uGNI library version %s (%u)", gni_version.ugni_build_string, gni_version.ugni_version);

	/* Allocate the endpoint handles array */
	peer_endpoints = (ugnidev_endpoint_t*)calloc(num_ranks, sizeof(ugnidev_endpoint_t));
	if(peer_endpoints == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "calloc returned error %d: %s", errno, strerror(errno));

	/* Get from the hostfile all the GNI NIC addresses for all of the ranks */
        rc = read_hostfile(hostfile, num_ranks, peer_endpoints);
        if(rc != UGNIDEV_OK)
		return rc;

	/* Set some info for my NIC */
	nic.rank = my_rank;
	nic.gni_nic_dev = nic_dev_type;
	nic.id = peer_endpoints[my_rank].peer_nic_id;
	nic.addr = peer_endpoints[my_rank].peer_nic_addr;

	LOG_DEBUG("Using NIC %s: NIC id %u, NIC address %u", get_nic_str(nic.gni_nic_dev), nic.id, nic.addr);

	/* Get ptag value */
	rc = get_ptag(&ptag);
	if(rc != UGNIDEV_OK)
		return rc;

	/* Get cookie value */
	rc = get_cookie(&cookie);
	if(rc != UGNIDEV_OK)
		return rc;

	LOG_TRACE("ptag %u, cookie %u", ptag, cookie);

	/* Create a communication domain */
	rc_gni = GNI_CdmCreate(my_rank, ptag, cookie, modes, &cdm_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CdmCreate returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CdmCreate: communication domain has been created");

	/* Attach the communication domain with the GNI NIC device */
	rc_gni = GNI_CdmAttach(cdm_handle, nic.id, &nic.pe_addr, &nic.gni_nic_handle);
	if (rc != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CdmAttach returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CdmAttach done: NIC id %u, NIC address %u, NIC PE addr %u", nic.id, nic.addr, nic.pe_addr);

	/* Create two completion queues for my NIC: local and remote */
	rc_gni = GNI_CqCreate(nic.gni_nic_handle, UGNIDEV_LOCAL_CQ_SIZE, 0, GNI_CQ_NOBLOCK, NULL, NULL, &local_cq_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CqCreate returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CqCreate: local CQ has been created with %u entries", UGNIDEV_LOCAL_CQ_SIZE);

	rc_gni = GNI_CqCreate(nic.gni_nic_handle, UGNIDEV_REMOTE_CQ_SIZE, 0, GNI_CQ_NOBLOCK, NULL, NULL, &dst_cq_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CqCreate returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CqCreate: destination CQ has been created with %u entries", UGNIDEV_REMOTE_CQ_SIZE);

	/* Save the handle of the local CQ used by this NIC */
	nic.gni_local_cq_handle = local_cq_handle;

	/* 
	 * ATM, we only use one GNI NIC device, so all the endpoints use this NIC. 
	 * We only have one destination CQ, so all the FMA SMSG mailboxes use the same one.
	 */
	for(i = 0; i<num_ranks; i++)
	{
		peer_endpoints[i].nic = &nic;
		peer_endpoints[i].gni_dst_cq_handle = dst_cq_handle;
	}

	/* Setup FMA SMSG and get the maximum message size that can be sent using this mechanism */
	rc = fma_smsg_setup(&nic, num_ranks, &fma_smsg_max_msg_size);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Set the EAGER protocol threshold
	 * FMA SMSG messages are always sent using the EAGER protocol
	 */
	eager_threshold = check_env_uint32_var(UGNIDEV_EAGER_THRESHOLD_VAR_NAME, UGNIDEV_EAGER_THRESHOLD, fma_smsg_max_msg_size, UGNIDEV_EAGER_THRESHOLD_MAX);

	/* Get the RDMA threshold (switching from FMA DM to BTE) */
	rc = rdma_get_threshold(&rdma_threshold);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_INFO("eager_threshold %u, fma_smsg_max_msg_size %u, rdma_threshold %u", eager_threshold, fma_smsg_max_msg_size, rdma_threshold);

	/* Create some required lists */
	rc = create_req_list(&send_req_list);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = create_req_list(&posted_recv_req_list);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = create_req_list(&unexp_recv_req_list);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = create_req_list(&compl_recv_req_list);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = create_list(&rdma_wait_list);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = ptr_array_create(&smsg_pending_list, UGNIDEV_SMSG_LIST_SIZE, UINT32_MAX, UGNIDEV_SMSG_LIST_SIZE);
	if (rc != UGNIDEV_OK)
		return rc;

	/*
	 * Create two shared pool of buffers to be used for EAGER messages > fma_smsg_max_msg_size
	 *
	 * Default: UGNIDEV_EAGER_POOL_NUM_BUFS
	 *
	 * This pool is static, so its maximum size is equals to its initial size
	 */
	num_eager_bufs = check_env_uint32_var(UGNIDEV_EAGER_NUM_BUFS_VAR_NAME, UGNIDEV_EAGER_POOL_NUM_BUFS, UGNIDEV_EAGER_POOL_NUM_BUFS_MIN, UGNIDEV_EAGER_POOL_NUM_BUFS_MAX);
	eager_pool_size = (num_eager_bufs/2)*eager_threshold;

        rc = create_msg_buf_pool(&eager_send_pool, eager_pool_size,  eager_pool_size, eager_threshold);
        if (rc != UGNIDEV_OK)
                return rc;

        rc = create_msg_buf_pool(&eager_recv_pool,  eager_pool_size,  eager_pool_size, eager_threshold);
        if (rc != UGNIDEV_OK)
                return rc;

	/* Buffers of both EAGER pools must be registered with the NIC */
	rc = register_msg_buf_pool(&eager_send_pool, nic.gni_nic_handle, NULL);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = register_msg_buf_pool(&eager_recv_pool, nic.gni_nic_handle, NULL);
	if (rc != UGNIDEV_OK)
		return rc;

	/*
	 * Create the shared pool of buffers to be used for unexpected EAGER messages <= fma_smsg_max_msg_size
	 *
	 * Default: UGNIDEV_UNEXP_POOL_SIZE
	 *
	 * This pool is dynamic and it can grow up to UGNIDEV_UNEXP_POOL_MAX_SIZE
	 */
	unexp_pool_size = check_env_uint32_var(UGNIDEV_UNEXP_POOL_SIZE_VAR_NAME, UGNIDEV_UNEXP_POOL_SIZE, UGNIDEV_UNEXP_POOL_MIN_SIZE, UGNIDEV_UNEXP_POOL_MAX_SIZE);

	rc = create_msg_buf_pool(&unexp_shared_pool, UGNIDEV_UNEXP_POOL_MAX_SIZE, unexp_pool_size, fma_smsg_max_msg_size + MSG_HEADER_SIZE);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Allocate all my FMA SMSG mailboxes */
	rc = fma_smsg_alloc_mboxes(&nic, peer_endpoints, num_ranks, dst_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_TRACE("Connecting loop started");

	/* Connect to remote peers. This creates/binds the GNI endpoints */
	do
	{
		for(i = 0; i<num_ranks; i++)
		{
			if(my_rank == i)
				/* Do not connect to myself */
				continue;

			if(peer_endpoints[i].state == UGNIDEV_EP_STATE_CONNECTED)
				continue;

			rc = ep_connect_progress(&(peer_endpoints[i]));
			if (rc != UGNIDEV_OK)
				return rc;

			if(peer_endpoints[i].state == UGNIDEV_EP_STATE_CONNECTED)
				nconnected++;
		}

		if(nconnected == (num_ranks - 1))
			break;

		rc = ep_datagram_progress(&nic, peer_endpoints);
		if (rc != UGNIDEV_OK)
			return rc;

	}while(1);

	LOG_DEBUG("Connecting loop finished");

	/* Check the maximum number of concurrent memory registrations a process can hold */	
	rc = get_max_reg(num_eager_bufs+1, local_nranks, nic.id, ptag, &mem_reg_max);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Check whether the registration cache must be used */
	use_regcache = check_env_bool_var(UGNIDEV_RCACHE_VAR_NAME, true);

	/* Check the maximum number of buffers that can be inserted in the registration cache */
	regcache_max_nbuf = check_env_int32_var(UGNIDEV_RCACHE_MAX_NUM_BUFS_VAR_NAME, UGNIDEV_RCACHE_MAX_NUM_BUFS, INT32_MIN, INT32_MAX);

	/* Create the registration cache */
	rc = create_reg_cache(&regcache, &nic, use_regcache, regcache_max_nbuf, mem_reg_max);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_INFO("num_eager_bufs %u, unexp_pool_size %u, use_regcache %u, mem_reg_max %d, regcache_max_nbuf %d", num_eager_bufs, unexp_pool_size, use_regcache, mem_reg_max, regcache_max_nbuf);

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Finalize(void)
{
	ugnidev_error_t rc;
	gni_return_t rc_gni;
	int i;

	/* Destroy all lists */
	destroy_req_list(&send_req_list);
	destroy_req_list(&posted_recv_req_list);
	destroy_req_list(&unexp_recv_req_list);
	destroy_req_list(&compl_recv_req_list);
	destroy_list(&rdma_wait_list);
	prt_array_destroy(&smsg_pending_list);
	
	/* Deregister buffers in both EAGER pools */
	rc = deregister_msg_buf_pool(&eager_send_pool, nic.gni_nic_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = deregister_msg_buf_pool(&eager_recv_pool, nic.gni_nic_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Destroy EAGER and unexpected pools */
	destroy_msg_buf_pool(&eager_send_pool);
	destroy_msg_buf_pool(&eager_recv_pool);
	destroy_msg_buf_pool(&unexp_shared_pool);

	/* Destroy the registration cache */
	destroy_reg_cache(&regcache);

	/* Deallocate all my FMA SMSG mailboxes */
	rc = fma_smsg_dealloc_mboxes(&nic);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Disconnect from remote peers. This unbinds/destroys the GNI endpoints */
	for(i = 0; i<num_ranks; i++)
	{
		if(my_rank == i)
			continue;

		rc = ep_disconnect(&(peer_endpoints[i]));
		if (rc != UGNIDEV_OK)
			return rc;
	}

	/* Free allocated memory */
	free(peer_endpoints);

	/* Destroy the completion queues */
	rc_gni = GNI_CqDestroy(local_cq_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CqDestroy returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CqDestroy: local CQ has been destroyed");

	rc_gni = GNI_CqDestroy(dst_cq_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CqDestroy returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CqDestroy: destination CQ has been destroyed");

	/* Destroy the communication domain */
	rc_gni = GNI_CdmDestroy(cdm_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_CdmDestroy returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_DEBUG("GNI_CdmDestroy: communication domain has been destroyed");

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Isend(void *buf, uint32_t len, uint32_t rank, uint32_t tag, ugnidev_req_t *request)
{
	ugnidev_error_t rc;
	ugnidev_req_t req;
	
	/* RENDEZVOUS PROTOCOL */
	if(len > eager_threshold)
		return UGNIDEV_Issend(buf, len, rank, tag, request);

	/* EAGER PROTOCOL */

	/* Insert a send request in the posted queue */
	if ((req = insert_req(&send_req_list)) == NULL)
	        return UGNIDEV_ERR_OUT_OF_MEMORY;

	/* Prepare the send request */
	prepare_send_req(&peer_endpoints[rank], buf, len, tag, req);
	*request = req;

	/* Local Communication */
	if(rank == my_rank)
	{
		req->msg_header.type = UGNIDEV_MSG_SELF_SEND;

		rc = self_send(req);
		if (rc != UGNIDEV_OK)
			return rc;

		return UGNIDEV_OK;
	}

	req->msg_header.type = (len <= fma_smsg_max_msg_size)? UGNIDEV_MSG_EAGER_FMA_SMSG : rdma_eager_msg_type(req->buf_len);

	switch(req->msg_header.type)
	{
		/* EAGER send using FMA SMSG */
		case UGNIDEV_MSG_EAGER_FMA_SMSG:
		{
			/* Send the FMA SMSG message */
			rc = fma_smsg_send(req->buf_addr, req->buf_len, req);
			if (rc != UGNIDEV_OK)
				return rc;
		}break;

		/* EAGER send using RDMA (FMA DM or BTE) */
		case UGNIDEV_MSG_EAGER_PUT_INIT:
		{
			/* Get a message buffer from the EAGER pool */
			req->msg_buf = get_msg_buf(&eager_send_pool);

			/* Send EAGER PUT INIT control message */
			rc = rdma_eager_put_init(req);
			if (rc != UGNIDEV_OK)
				return rc;
		}break;
		case UGNIDEV_MSG_EAGER_GET_INIT:
		{
			/* Get a message buffer from the EAGER pool */
			req->msg_buf = get_msg_buf(&eager_send_pool);

			if(req->msg_buf == NULL)
			{
				/* Out of EAGER buffers: fallback to RDMA PUT */
				req->msg_header.type = UGNIDEV_MSG_EAGER_PUT_INIT;

				/* Send EAGER PUT INIT control message */
				rc = rdma_eager_put_init(req);
				if (rc != UGNIDEV_OK)
					return rc;
			}
			else
			{
				/* Send EAGER GET INIT control message */
				rc = rdma_eager_get_init(req);
				if (rc != UGNIDEV_OK)
					return rc;
			}
		}break;
		default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(req->msg_header.type), req->msg_header.type);
	}
	
	//Progress the local CQ
	rc = ugnidev_process_local_cq(local_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_DEBUG("Isend: rank %u, tag 0x%x, len %u, msg_type %s (req 0x%x, remove %d)", rank, tag, len, get_msg_type_str(req->msg_header.type), req, req->remove);

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Issend(void *buf, uint32_t len, uint32_t rank, uint32_t tag, ugnidev_req_t *request)
{
	ugnidev_error_t rc;
	ugnidev_req_t req;
	
	/* RENDEZVOUS PROTOCOL */

	/* Insert a send request in the posted queue */
	if ((req = insert_req(&send_req_list)) == NULL)
	        return UGNIDEV_ERR_OUT_OF_MEMORY;

	/* Prepare the send request */
	prepare_send_req(&peer_endpoints[rank], buf, len, tag, req);
	*request = req;

	/* Local Communication */
	if(rank == my_rank)
	{
		req->msg_header.type = UGNIDEV_MSG_SELF_SEND;

		rc = self_send(req);
		if (rc != UGNIDEV_OK)
			return rc;

		return UGNIDEV_OK;
	}

	req->msg_header.type = rdma_rndzv_msg_type(req->buf_addr, req->buf_len);

	switch(req->msg_header.type)
	{
		case UGNIDEV_MSG_RNDZV_PUT_INIT:
		{
			/* First send the control message, then register the message buffer (if needed) */

			/* Send RENDEZVOUS PUT INIT control message */
			rc = rdma_rndzv_put_init(req);
			if (rc != UGNIDEV_OK)
				return rc;

			rc = get_reg_cache_msg_buf(&regcache, req);
			if (rc != UGNIDEV_OK && rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
				return rc;
		}break;
		case UGNIDEV_MSG_RNDZV_GET_INIT:
		{
			/* First register the message buffer (if needed), then send the control message */

			rc = get_reg_cache_msg_buf(&regcache, req);
			if (rc != UGNIDEV_OK)
			{
				if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
					return rc;

				/* Out of memory registrations:	fallback to RDMA PUT */
				req->msg_header.type = UGNIDEV_MSG_RNDZV_PUT_INIT;

				/* Send RENDEZVOUS PUT INIT control message */
				rc = rdma_rndzv_put_init(req);
				if (rc != UGNIDEV_OK)
					return rc;
			}
			else
			{
				/* Send RENDEZVOUS GET INIT control message */
				rc = rdma_rndzv_get_init(req);
				if (rc != UGNIDEV_OK)
					return rc;
			}
		}break;
		default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(req->msg_header.type), req->msg_header.type);
	}
	
	//Progress the local CQ
	rc = ugnidev_process_local_cq(local_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_DEBUG("Issend: rank %u, tag 0x%x, len %u, msg_type %s (req 0x%x, remove %d)", rank, tag, len, get_msg_type_str(req->msg_header.type), req, req->remove);

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Irecv(void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_req_t *request)
{
	ugnidev_error_t rc;
	ugnidev_req_t req;

	/* First check the unexpected recv list and remove request if found */
	req = match_unexp_req(&unexp_recv_req_list, rank, tag, tag_mask, true);

	if(req == NULL)
	{
		LOG_TRACE("Prepost");
		/* Prepost before arrival, add recv request to posted queue */
		if ((req = insert_req(&posted_recv_req_list)) == NULL)
		        return UGNIDEV_ERR_OUT_OF_MEMORY;

		/* Prepare the recv request */
		if(rank != UGNIDEV_ANY_RANK)
			prepare_recv_req(&peer_endpoints[rank], buf, len, rank, tag, tag_mask, req);
		else
			prepare_recv_req(NULL, buf, len, rank, tag, tag_mask, req);
	}
	else
	{
		LOG_TRACE("Unexpected");

		switch (req->state)
		{
			case UGNIDEV_REQ_STATE_COMPLETED:
			{
				/* Append the request to the completed list */
				append_req(&compl_recv_req_list, req);

				switch(req->msg_header.type)
				{
					case UGNIDEV_MSG_EAGER_FMA_SMSG:
					{
						/* Copy the received data from the message buffer to the user buffer */
						memcpy(buf, req->msg_buf->buf_addr, req->msg_header.len);
						/* Put the message buffer back to the unexpected pool */
						put_msg_buf(&unexp_shared_pool, req->msg_buf);
						/* This request can be removed */
						req->remove = true;
					}break;
					case UGNIDEV_MSG_EAGER_PUT_CTS:
					case UGNIDEV_MSG_EAGER_GET_END:
					{
						if(req->msg_buf->from_pool == true)
						{
							/* Copy the received data from the message buffer to the user buffer */
							memcpy(buf, req->msg_buf->buf_addr, req->msg_header.len);
							/* Put the message buffer back to the EAGER pool */
							put_msg_buf(&eager_recv_pool, req->msg_buf);
						}
						else
						{
							/* Put the message buffer back to the regcache */
							rc = put_reg_cache_msg_buf(&regcache, req);
							if (rc != UGNIDEV_OK)
								return rc;
						}
					}break;
					default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(req->msg_header.type), req->msg_header.type);
				}
			}break;
			case UGNIDEV_REQ_STATE_UNEXP: /* Not done yet */
			{
				switch(req->msg_header.type)
				{
					case UGNIDEV_MSG_SELF_SEND:
					{
						/* Local Communication */
						req->buf_addr = buf;
						req->buf_len = len;

						rc = self_recv(req);
						if (rc != UGNIDEV_OK)
							return rc;

						if(req->state != UGNIDEV_REQ_STATE_COMPLETED)
							ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request state: %s", get_req_state_str(req->state));
					}break;
					case UGNIDEV_MSG_EAGER_PUT_INIT:
					case UGNIDEV_MSG_EAGER_PUT_CTS:
					case UGNIDEV_MSG_EAGER_PUT_RTR:
					case UGNIDEV_MSG_EAGER_GET_INIT:
					{
						req->buf_addr = buf;
						req->buf_len = len;
						/* Set this recv request as matched */
						req->state = UGNIDEV_REQ_STATE_MATCHED;
						/* Append this recv request to posted queue */
						append_req(&posted_recv_req_list, req);
					}break;
					case UGNIDEV_MSG_RNDZV_PUT_INIT:
					case UGNIDEV_MSG_RNDZV_GET_INIT:
					{
						req->buf_addr = buf;
						req->buf_len = len;
						/* Set this recv request as matched */
						req->state = UGNIDEV_REQ_STATE_MATCHED;
						/* Append this recv request to posted queue */
						append_req(&posted_recv_req_list, req);

						rc = get_reg_cache_msg_buf(&regcache, req);
						if (rc != UGNIDEV_OK)
						{
							if (rc != UGNIDEV_ERR_OUT_OF_RESOURCE)
								return rc;

							/* Out of memory registrations */
							LOG_WARN("Out of memory registrations");
							/* Append this RDMA request to the wait list */
							append_item(&rdma_wait_list, (void*)req);
						}
						else
						{
							/* Process this recv request */
							rc = rdma_rndzv_recv(req);
							if (rc != UGNIDEV_OK)
								return rc;
						}
					}break;
					default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid msg type: %s (%u)", get_msg_type_str(req->msg_header.type), req->msg_header.type);
				}
			}break;
			default: ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request state: %s", get_req_state_str(req->state));
		}
	}

	//Progress the destination CQ
	rc = ugnidev_process_dst_cq(dst_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	*request = req;

	LOG_DEBUG("Irecv: rank %u, tag 0x%x, tag_mask 0x%x, len %u (req 0x%x, remove %d)", rank, tag, tag_mask, len, req, req->remove);

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Test(ugnidev_req_t *request, ugnidev_status_t *status)
{
	ugnidev_error_t rc;
	ugnidev_req_t req = *request;

	//Make progress
	rc = ugnidev_progress(req, local_cq_handle, dst_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	if(req->state == UGNIDEV_REQ_STATE_COMPLETED)
	{
		if(status != NULL)
		{
			status->peer_rank = req->msg_header.peer_rank;
			status->tag = req->msg_header.tag;
			status->len = req->msg_header.len;
		}

		rc = finish_req(req);
		if (rc != UGNIDEV_OK)
			return rc;

		return UGNIDEV_OK;
	}

	return UGNIDEV_OK_NOT_COMPLETED;
}

ugnidev_error_t UGNIDEV_Wait(ugnidev_req_t *request, ugnidev_status_t *status)
{
	ugnidev_error_t rc;
	ugnidev_req_t req = *request;

	do
	{
		rc = UGNIDEV_Test(request, status);
		if (rc == UGNIDEV_OK)
			break;

		if (rc != UGNIDEV_OK_NOT_COMPLETED)
			return rc;
	}while(1);

	if(req->state != UGNIDEV_REQ_STATE_COMPLETED)
		ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request state: %s", get_req_state_str(req->state));

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Send(void *buf, uint32_t len, uint32_t rank, uint32_t tag)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;

	rc = UGNIDEV_Isend(buf, len, rank, tag, &request);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = UGNIDEV_Wait(&request, NULL);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Ssend(void *buf, uint32_t len, uint32_t rank, uint32_t tag)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;

	rc = UGNIDEV_Issend(buf, len, rank, tag, &request);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = UGNIDEV_Wait(&request, NULL);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Recv(void *buf, uint32_t len, uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;

	rc = UGNIDEV_Irecv(buf, len, rank, tag, tag_mask, &request);
	if (rc != UGNIDEV_OK)
		return rc;

	rc = UGNIDEV_Wait(&request, status);
	if (rc != UGNIDEV_OK)
		return rc;

	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Iprobe(uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;

	//Make progress
	rc = ugnidev_progress(NULL, local_cq_handle, dst_cq_handle);
	if (rc != UGNIDEV_OK)
		return rc;

	/* Check the unexpected recv list but do not remove request if found */
	request = match_unexp_req(&unexp_recv_req_list, rank, tag, tag_mask, false);

	if(request == NULL)
		return UGNIDEV_OK_NOT_COMPLETED;

	if(request->state != UGNIDEV_REQ_STATE_UNEXP && request->state != UGNIDEV_REQ_STATE_COMPLETED)
		ERROR(UGNIDEV_ERR_INTERNAL, "Invalid request state: %s", get_req_state_str(request->state));

	if(status != NULL)
	{
		status->peer_rank = request->msg_header.peer_rank;
		status->tag = request->msg_header.tag;
		status->len = request->msg_header.len;
	}
	return UGNIDEV_OK;
}

ugnidev_error_t UGNIDEV_Probe(uint32_t rank, uint32_t tag, uint32_t tag_mask, ugnidev_status_t *status)
{
	ugnidev_error_t rc;

	do
	{
		rc = UGNIDEV_Iprobe(rank, tag, tag_mask, status);
		if (rc == UGNIDEV_OK)
			break;

		if (rc != UGNIDEV_OK_NOT_COMPLETED)
			return rc;
	}while(1);

	return UGNIDEV_OK;
}

