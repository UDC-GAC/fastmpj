#include "rdma_cm.h"

extern uint16_t rank;

struct rdma_event_channel* RDMA_CM_CreateChannel()
{
	struct rdma_event_channel *rdma_channel = NULL;
	int flags;

	if((rdma_channel = rdma_create_event_channel()) == NULL)
	{
		perror("RDMA_CM_CreateChannel(): rdma_create_event_channel");
		return NULL;
	}

	/* rdma_get_cm_event may discard an event and look for the next one, so it could block even if poll says that there is something to read */
	if((flags = fcntl(rdma_channel->fd, F_GETFL)) == -1 || fcntl(rdma_channel->fd, F_SETFL, flags | O_NONBLOCK) == -1)
	{
		perror("RDMA_CM_CreateChannel(): fcntl");
		rdma_destroy_event_channel(rdma_channel);
		return NULL;
	}

 	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_CreateChannel(): Channel created\n",rank);
      	#endif

	return rdma_channel;
}

int RDMA_CM_CreateSocket(struct rdma_event_channel *rdma_channel, struct rdma_cm_id **socket)
{
	if(rdma_create_id(rdma_channel, socket, NULL, RDMA_PS_TCP) != 0)
	{
		perror("RDMA_CM_CreateSocket(): rdma_create_id");
		return -1;
	}

	return 0;
}

int RDMA_CM_ListenOnSocket(struct rdma_cm_id *socket, int port, int queue)
{
	struct sockaddr_in addr;

	memset(&addr, 0, sizeof(addr));
	addr.sin_family = AF_INET;
	addr.sin_port = htons(port);

	if(rdma_bind_addr(socket, (struct sockaddr *) &addr) != 0)
	{
		perror("RDMA_CM_ListenOnSocket(): rdma_bind_addr");
		return -1;
	}

	if(rdma_listen(socket, queue) != 0)
	{
   		perror("RDMA_CM_ListenOnSocket(): rdma_listen");
                return -1;
	}

   	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_ListenOnSocket(): Listening on port %d\n",rank,port);
	#endif
	return 0;
}

void RDMA_CM_DestroyChannel(struct rdma_event_channel *rdma_channel)
{
	rdma_destroy_event_channel(rdma_channel);
}

int RDMA_CM_DestroySocket(struct rdma_cm_id *socket)
{
	if(rdma_destroy_id(socket) != 0)
	{
 		perror("RDMA_CM_DestroySocket(): rdma_destroy_id");
                return -1;
	}

	return 0;
}

int RDMA_CM_GetEvent(struct rdma_event_channel* rdma_channel, struct rdma_cm_event **event, int timeout_ms)
{
	struct pollfd p = { .fd = rdma_channel->fd, .events = POLLIN };
	int ready = poll(&p, 1, timeout_ms);

	if(ready == 0 || (ready == -1 && errno == EINTR))
		return 1;

	if(ready == -1)
	{
		perror("RDMA_CM_GetEvent(): poll");
		return -1;
	}

	if(rdma_get_cm_event(rdma_channel, event) != 0)
	{
		if(errno == EAGAIN || errno == EINTR)
			return 1;

 		perror("RDMA_CM_GetEvent(): rdma_get_cm_event");
                return -1;
	}

	return 0;
}

int RDMA_CM_AckEvent(struct rdma_cm_event *event)
{
    	if(rdma_ack_cm_event(event) != 0)
	{
 		perror("RDMA_CM_AckEvent(): rdma_ack_cm_event");
                return -1;
	}
	return 0;
}

const char* RDMA_CM_GetEventString(enum rdma_cm_event_type event)
{
	return rdma_event_str(event);
}

int RDMA_CM_ResolveAddress(struct rdma_cm_id *socket, const char *hostname, int port)
{
	struct addrinfo *res;
	struct sockaddr_in sin;
	char *service;
	struct addrinfo hints = {
		.ai_family   = AF_INET,
		.ai_socktype = SOCK_STREAM
	};

        if(asprintf(&service, "%d", port) == -1)
                return -1;

 	if(getaddrinfo(hostname, service, &hints, &res) != 0)
	{
     		perror("RDMA_CM_ResolveAddress(): getaddrinfo");
                return -1;
	}

	sin.sin_addr.s_addr = ((struct sockaddr_in*)res->ai_addr)->sin_addr.s_addr;
	sin.sin_family = AF_INET;
	sin.sin_port = htons(port);

  	if(rdma_resolve_addr(socket, NULL, (struct sockaddr *)&sin, TIMEOUT_IN_MS) != 0)
	{
		perror("RDMA_CM_ResolveAddress(): rdma_resolve_addr");
                return -1;
	}

      	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_ResolveAddress(): started resolving address for %s in port %d\n",rank,hostname,port);
	#endif

  	freeaddrinfo(res);

	return 0;
}

int RDMA_CM_Accept(struct rdma_cm_id *socket)
{
	struct rdma_conn_param cm_params;
	struct ibv_device_attr device;

        if(GetRDMADeviceAttributes(socket->verbs,&device) == -1)
                return -1;

	memset(&cm_params, 0, sizeof(struct rdma_conn_param));
	/* Some HCAs fail when the next two parameters are manually set */
	cm_params.responder_resources = MIN(device.max_qp_rd_atom,device.max_qp_init_rd_atom);
	cm_params.initiator_depth = MIN(device.max_qp_rd_atom,device.max_qp_init_rd_atom);
        cm_params.flow_control = 1;
        cm_params.retry_count = IBVX_QP_RETRY_COUNT;
        cm_params.rnr_retry_count = IBVX_QP_RNR_RETRY_COUNT;
        cm_params.srq = 0;

	if(rdma_accept(socket, &cm_params) != 0)
	{
 		perror("RDMA_CM_Accept(): rdma_accept");
                return -1;
	}

      	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_Accept(): Connection accepted\n",rank);
      	#endif

	return 0;
}

struct ibv_qp* RDMA_CM_CreateQP(struct rdma_cm_id *socket, struct ibv_pd *pd, struct ibv_cq *sendCQ, struct ibv_cq *recvCQ)
{
	struct ibv_qp_init_attr qp_init_attr;

        ConfigureQP_RC(&qp_init_attr, pd, sendCQ, recvCQ);

        if(rdma_create_qp(socket, pd, &qp_init_attr) != 0)
        {
                perror("RDMA_CM_CreateQP(): rdma_create_qp");
                return NULL;
        }

	return socket->qp;
}

int RDMA_CM_DestroyQP(struct rdma_cm_id *socket)
{
	rdma_destroy_qp(socket);

        return 0;
}

void RDMA_CM_SetupQP(struct ibv_context *context, struct ibv_qp *qp)
{
	if(QP_Rts2Sqd(qp) == -1)
		return;

	if(QP_Sqd2Sqd(context, qp) == -1)
		return;

	if(QP_Sqd2Rts(qp) == -1)
		return;
}

int RDMA_CM_ResolveRoute(struct rdma_cm_id *socket)
{
  	if(rdma_resolve_route(socket, TIMEOUT_IN_MS) != 0)
	{
        	perror("RDMA_CM_ResolveRoute(): rdma_resolve_route");
                return -1;
	}

	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_ResolveRoute(): Route resolved\n",rank);
	#endif

	return 0;
}

int RDMA_CM_Connect(struct rdma_cm_id *socket, uint16_t peer_rank)
{
	struct rdma_conn_param cm_params;
	struct ibv_device_attr device;

	if(GetRDMADeviceAttributes(socket->verbs,&device) == -1)
		return -1;

  	memset(&cm_params, 0, sizeof(struct rdma_conn_param));
	/* Some HCAs fail when the next two parameters are manually set */
	cm_params.responder_resources = MIN(device.max_qp_rd_atom,device.max_qp_init_rd_atom);
	cm_params.initiator_depth = MIN(device.max_qp_rd_atom,device.max_qp_init_rd_atom);
	cm_params.flow_control = 1;
	cm_params.retry_count = IBVX_QP_RETRY_COUNT;
	cm_params.rnr_retry_count = IBVX_QP_RNR_RETRY_COUNT;
	cm_params.srq = 0;
	cm_params.private_data = &rank;
	cm_params.private_data_len = sizeof(rank);

	if(rdma_connect(socket, &cm_params) != 0)
	{
		perror("RDMA_CM_Connect(): rdma_connect");
                return -1;
	}

      	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_Connect(): connecting to process %u\n",rank,peer_rank);
      	#endif

	return 0;
}

int RDMA_CM_Disconnect(struct rdma_cm_id *socket, uint16_t peer_rank)
{
	if(rdma_disconnect(socket) != 0)
	{
		perror("RDMA_CM_Disconnect(): rdma_disconnect");
                return -1;
	}

     	#ifdef DEBUG4
        fprintf(stderr,"Rank %u->RDMA_CM_Disconnect(): disconnecting from process %u\n",rank,peer_rank);
      	#endif

	return 0;
}

