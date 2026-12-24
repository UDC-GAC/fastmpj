#ifndef _RDMA_CM_H
#define _RDMA_CM_H

#include <stdio.h>
#include <netdb.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <rdma/rdma_cma.h>
#include "ibvx_priv.h"
#include "ibv.h"

//OpenMPI 1.4 and 1.5 : 1000
//MVAPICH2 1.6 and 1.7: 2000
#define TIMEOUT_IN_MS 1000

#define MIN(a,b) (((a)<(b))?(a):(b))

struct rdma_event_channel* RDMA_CM_CreateChannel();
void RDMA_CM_DestroyChannel(struct rdma_event_channel *rdma_channel);
int RDMA_CM_CreateSocket(struct rdma_event_channel *rdma_channel, struct rdma_cm_id **socket);
int RDMA_CM_DestroySocket(struct rdma_cm_id *socket);
int RDMA_CM_ListenOnSocket(struct rdma_cm_id *socket, int port, int queue);
/* Waits timeout_ms milliseconds at most. Returns 0 with an event, 1 if there is none (it may return before that time) and -1 if it fails */
int RDMA_CM_GetEvent(struct rdma_event_channel* rdma_channel, struct rdma_cm_event **event, int timeout_ms);
int RDMA_CM_AckEvent(struct rdma_cm_event *event);
const char* RDMA_CM_GetEventString(enum rdma_cm_event_type event);
struct ibv_qp* RDMA_CM_CreateQP(struct rdma_cm_id *socket, struct ibv_pd *pd, struct ibv_cq *sendCQ, struct ibv_cq *recvCQ);
void RDMA_CM_SetupQP(struct ibv_context *context, struct ibv_qp *qp);
int RDMA_CM_DestroyQP(struct rdma_cm_id *socket);
int RDMA_CM_ResolveAddress(struct rdma_cm_id *socket, const char *hostname, int port);
int RDMA_CM_ResolveRoute(struct rdma_cm_id *socket);
int RDMA_CM_Connect(struct rdma_cm_id *socket, uint16_t peer_rank);
int RDMA_CM_Disconnect(struct rdma_cm_id *socket, uint16_t peer_rank);
int RDMA_CM_Accept(struct rdma_cm_id *socket);

#endif /* _RDMA_CM_H */

