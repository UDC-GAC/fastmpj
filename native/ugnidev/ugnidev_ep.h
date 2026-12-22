
#ifndef _Included_ugnidev_ep_h
#define _Included_ugnidev_ep_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <gni_pub.h>
#include "ugnidev_priv.h"
#include "ugnidev_list.h"
#include "ugnidev_debug.h"


typedef enum ugnidev_ep_state {
	UGNIDEV_EP_STATE_INIT = 0,
	UGNIDEV_EP_STATE_CONNECTING,
	UGNIDEV_EP_STATE_CONNECTED
} ugnidev_ep_state_t;

typedef struct ugnidev_endpoint
{
	ugnidev_nic_t		*nic;			/* GNI NIC device this endpoint is using */
	ugnidev_ep_state_t	state;			/* EP connection state */
	gni_ep_handle_t		gni_ep_handle;		/* GNI endpoint handle */
	gni_smsg_attr_t		local_fma_smsg_attr;	/* FMA SMSG local attributes */
	gni_cq_handle_t		gni_dst_cq_handle;	/* GNI handle of the destination CQ that is used by this endpoint for FMA SMSG */
	ugnidev_list_t		smsg_wait_list;		/* Wait list of SMSG messages to send */
	/* Some remote peer information */
	uint32_t		peer_rank;		/* Rank of the remote peer */
	uint32_t		peer_nic_id;		/* Device identifier of the GNI NIC at the remote peer */
	uint32_t		peer_nic_addr;		/* Physical address of the GNI NIC at the remote peer */
	gni_smsg_attr_t		peer_fma_smsg_attr;	/* FMA SMSG attributes at the remote peer */
} ugnidev_endpoint_t;


ugnidev_error_t ep_init(ugnidev_endpoint_t *ep, const uint32_t peer_rank, const uint32_t nic_id, const uint32_t nic_address);
ugnidev_error_t ep_connect_progress(ugnidev_endpoint_t *ep);
ugnidev_error_t ep_disconnect(ugnidev_endpoint_t *ep);
ugnidev_error_t ep_datagram_progress(ugnidev_nic_t *nic, ugnidev_endpoint_t *peer_endpoints);


#endif

