
#include "ugnidev_ep.h"
#include "ugnidev_fma_smsg.h"


ugnidev_error_t ep_init(ugnidev_endpoint_t *ep, const uint32_t peer_rank, const uint32_t nic_id, const uint32_t nic_address)
{
	ugnidev_error_t rc;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	ep->nic = NULL;
	ep->state = UGNIDEV_EP_STATE_INIT;
	ep->peer_rank = peer_rank;
	ep->peer_nic_id = nic_id;
	ep->peer_nic_addr = nic_address;

	rc = create_list(&ep->smsg_wait_list);
	if (rc != UGNIDEV_OK)
		return rc;

	memset(&ep->local_fma_smsg_attr, 0, sizeof (ep->local_fma_smsg_attr));
	memset(&ep->peer_fma_smsg_attr, 0, sizeof (ep->peer_fma_smsg_attr));

	return UGNIDEV_OK;
}

static ugnidev_error_t ep_post_datagram(ugnidev_endpoint_t *ep)
{
	gni_return_t rc_gni;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* 
	 * From gni_pub.h:
	 * Maximum length in bytes of a datagram transaction
	 * #define GNI_DATAGRAM_MAXSIZE    128
	 */
	rc_gni = GNI_EpPostDataWId(ep->gni_ep_handle, &ep->local_fma_smsg_attr, sizeof (ep->local_fma_smsg_attr), 
				&ep->peer_fma_smsg_attr, sizeof (ep->peer_fma_smsg_attr), ep->peer_rank);

	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_EpPostDataWId returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	LOG_TRACE("Datagram posted to rank %u", ep->peer_rank);

	return UGNIDEV_OK;
}

static ugnidev_error_t ep_connect_start(ugnidev_endpoint_t *ep)
{
	gni_return_t rc_gni;
	ugnidev_error_t rc;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	LOG_TRACE("Starting connection to remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	/* Create a logical GNI endpoint handle */
	rc_gni = GNI_EpCreate(ep->nic->gni_nic_handle, ep->nic->gni_local_cq_handle, &(ep->gni_ep_handle));
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_EpCreate returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	/* Bind the logical endpoint to the remote NIC address */
	rc_gni = GNI_EpBind(ep->gni_ep_handle, ep->peer_nic_addr, ep->peer_rank);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_EpBind returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	ep->state = UGNIDEV_EP_STATE_CONNECTING;

	LOG_DEBUG("GNI_EpCreate/GNI_EpBind done for remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	/* Use datagram to exchange FMA SMSG attributes with the remote peer */
	rc = ep_post_datagram(ep);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_TRACE("Exit");

	return UGNIDEV_OK;
}

static ugnidev_error_t ep_connect_finish(ugnidev_endpoint_t *ep)
{
	ugnidev_error_t rc;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	LOG_DEBUG("Finishing connection to remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	LOG_TRACE("Remote FMA SMSG attributes for peer rank %u: msg_type = %d, msg_buffer = %p, buff_size = %d, mbox_offset = %d, mbox_maxcredit = %d, msg_maxsize = %d", ep->peer_rank, ep->peer_fma_smsg_attr.msg_type, ep->peer_fma_smsg_attr.msg_buffer, ep->peer_fma_smsg_attr.buff_size, ep->peer_fma_smsg_attr.mbox_offset, ep->peer_fma_smsg_attr.mbox_maxcredit, ep->peer_fma_smsg_attr.msg_maxsize);

	ep->state = UGNIDEV_EP_STATE_CONNECTED;

	/* Initialize the FMA SMSG protocol for this endpoint */
	rc = fma_smsg_init(ep);
	if (rc != UGNIDEV_OK)
		return rc;

	LOG_DEBUG("EP connected to remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	return UGNIDEV_OK;
}

ugnidev_error_t ep_disconnect(ugnidev_endpoint_t *ep)
{
	gni_return_t rc_gni;
	ugnidev_error_t rc;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	LOG_TRACE("Disconnecting from remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	if (ep->state == UGNIDEV_EP_STATE_INIT)
	{
		/* nothing to do */
		LOG_TRACE("This endpoint is not connected");
		return UGNIDEV_OK;
	}

	rc_gni = GNI_EpUnbind(ep->gni_ep_handle);
	if (rc_gni == GNI_RC_NOT_DONE)
		LOG_WARN("GNI_EpUnbind returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
	else if(rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_EpUnbind returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	rc_gni = GNI_EpDestroy (ep->gni_ep_handle);
	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_EpDestroy returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	destroy_list(&ep->smsg_wait_list);

	ep->state = UGNIDEV_EP_STATE_INIT;

	LOG_DEBUG("GNI_EpUnbind/GNI_EpDestroy done for remote peer: rank %u, NIC id %u, NIC address %u", ep->peer_rank, ep->peer_nic_id, ep->peer_nic_addr);

	return UGNIDEV_OK;
}

ugnidev_error_t ep_connect_progress(ugnidev_endpoint_t *ep)
{
	ugnidev_error_t rc;

	/* Error check */
	if(ep == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if (ep->state == UGNIDEV_EP_STATE_CONNECTED)
	{
		/* nothing to do */
		LOG_TRACE("This endpoint is already connected");
		return UGNIDEV_OK;
	}

	if (ep->state == UGNIDEV_EP_STATE_INIT)
		return ep_connect_start(ep);

	if (ep->peer_fma_smsg_attr.msg_type != GNI_SMSG_TYPE_INVALID)
		return ep_connect_finish(ep);

	return UGNIDEV_OK;
}

ugnidev_error_t ep_datagram_progress(ugnidev_nic_t *nic, ugnidev_endpoint_t *peer_endpoints)
{
	gni_return_t rc_gni;
	uint64_t id;
	uint32_t peer_nic_addr, peer_rank;
	gni_post_state_t state;

	/* Error check */
	if(nic == NULL || peer_endpoints == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	/* Check for any datagram completion on the NIC associated with this endpoint */
	rc_gni = GNI_PostDataProbeById(nic->gni_nic_handle, &id);

	if (rc_gni == GNI_RC_SUCCESS)
	{
		LOG_TRACE("GNI_PostDataProbeById: Got datagram completion with id %u", id);

		/* Wait for the incoming datagram to complete. It should not block */
		rc_gni = GNI_EpPostDataWaitById(peer_endpoints[id].gni_ep_handle, id, -1, &state, &peer_nic_addr, &peer_rank);
		if (rc_gni != GNI_RC_SUCCESS)
			ERROR(UGNIDEV_ERR_GNI, "GNI_EpPostDataWaitById returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

		if(state != GNI_POST_COMPLETED)
			ERROR(UGNIDEV_ERR_GNI, "The state of the datagram transaction (%d) is not GNI_POST_COMPLETED", state);

 		LOG_DEBUG("Datagram completed from remote peer: rank %u, NIC address %u, state %d", peer_rank, peer_nic_addr, state);

		if(peer_endpoints[id].peer_rank != peer_rank)
			ERROR(UGNIDEV_ERR_INTERNAL, "Unexpected datagram completed from remote rank %u (expected rank %u)", peer_rank, peer_endpoints[id].peer_rank);

		return UGNIDEV_OK;
	}		

	/* No datagram completion */
	if (rc_gni == GNI_RC_NO_MATCH)
		return UGNIDEV_OK;

	ERROR(UGNIDEV_ERR_GNI, "GNI_PostDataProbeById returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
}

