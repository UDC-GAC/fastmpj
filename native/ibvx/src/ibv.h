#ifndef _IBV_H
#define _IBV_H

#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include <stdlib.h>
#include <sys/socket.h>
#include <infiniband/verbs.h>

//#define DEBUG_IBV

#define HAVE_MLNX_OFED

//#define HAVE_OLD_OFED				/* OFED <= 1.2 */

#define HAVE_IBV_DEVICE_TRANSPORT_TYPE		/* OFED >= 1.2 */

#define HAVE_RoCE                               /* OFED >= 1.5.1 */
/* 
 * RoCE is RDMA over Converged Ethernet.
 * RoCE allows InfiniBand transport over Ethernet networks, and it is also known as IBoE. 
 * It encapsulates IB transport and GRH headers in Ethernet L2 packets bearing a dedicated 
 * ether type.
 */

//#define HAVE_XRC				/* OFED >= 1.3 && OFED <= 1.5.4.1 */
/* 
 * OFED >= 3.5 does not support XRC, as now it is only supported in kernel.
 * 
*/


#define IBVX_MAX_DEST_RD_ATMOMIC        1
#define IBVX_OP_SEND			IBV_WR_SEND
#define IBVX_OP_RDMA_WRITE		IBV_WR_RDMA_WRITE
#define IBVX_OP_RDMA_READ		IBV_WR_RDMA_READ
#define IBVX_FLAG_SEND_SIGNALED		IBV_SEND_SIGNALED
#define IBVX_FLAG_SEND_FENCE		IBV_SEND_FENCE
#define IBVX_FLAG_SEND_INLINE		IBV_SEND_INLINE
#define IBVX_FLAG_SEND_NO_SIGNALED	10
#define IBVX_FLAG_SEND_NO_FENCE         20
#define IBVX_FLAG_SEND_NO_INLINE 	30

/* When the receiver has no buffers in the RQ and a message arrives, it sends an RNR NAK to the sender and tells it
the minimum time to wait before retrying. The documentation recommends 12.
OpenMPI and MXM use 25 
MVAPICH2 uses 12 */
#define IBVX_QP_MIN_RNR_TIMER 	25


/* The time that must pass before an ACK is declared lost is computed as 4.096us*(2^Local ACK Timeout). 
This parameter controls the exponent of that formula. The documentation recommends 14.
OpenMPI and MXM use 20 
MVAPICH2 uses 14
(0 disables the timer) */
#define IBVX_QP_TIMEOUT		20

/* Retry counter for Local ACK Timeout, NAK-sequence errors, etc. The documentation recommends
7, which is the maximum value */     	
#define IBVX_QP_RETRY_COUNT	7

/* Retry counter for an RNR NAK. The documentation recommends 7, which is the maximum and means
that it retries indefinitely */    
#define IBVX_QP_RNR_RETRY_COUNT	7

/* These two values can make the memory consumption grow when many QPs are created, since they control the
 * maximum number of pending WRs that a QP can have */
#define IBVX_QP_MAX_SEND_WR             256
#define IBVX_QP_MAX_RECV_WR             128
#define IBVX_QP_MAX_SEND_WR_MIN         64
#define IBVX_QP_MAX_RECV_WR_MIN         64

#define IBVX_IWARP_INLINE_SIZE		64

typedef enum {
    IBVX_RDMA_IB_DEVICE,     
    IBVX_RDMA_IWARP_DEVICE, 
    IBVX_RDMA_ROCE_DEVICE,    
    IBVX_RDMA_UNKNOWN_DEVICE,
} ibvx_rdma_device;

ibvx_rdma_device SetupContext(struct ibv_context *context, int port);
int printDeviceInfo(struct ibv_context *context,int port);
struct ibv_context* OpenRDMADevice(char *nombre,int port);
int CloseRDMADevice(struct ibv_context *contexto);
int GetRDMADeviceAttributes(struct ibv_context *contexto,struct ibv_device_attr *atributos);
int GetPortAttributes(struct ibv_context *contexto,int num,struct ibv_port_attr *atributos);
int GetGIDValue(struct ibv_context *contexto,int num,int index,union ibv_gid *gid);
struct ibv_pd* CreatePD(struct ibv_context *contexto);
int DestroyPD(struct ibv_pd *pd);
struct ibv_cq* CreateCQ(struct ibv_context *contexto,int numCQE);
int ResizeCQ(struct ibv_cq *cq,int numCQE);
int DestroyCQ(struct ibv_cq *cq);
struct ibv_mr* TryRegisterMR(struct ibv_pd *pd,void *address,uint32_t length);
struct ibv_mr* RegisterMR(struct ibv_pd *pd,void *address,uint32_t length);
int DeregisterMR(struct ibv_mr *mr);
void ConfigureQP_RC(struct ibv_qp_init_attr *qp_attr, struct ibv_pd *pd, struct ibv_cq *sendCQ, struct ibv_cq *recvCQ);
struct ibv_qp* CreateQP_RC(struct ibv_pd *pd,struct ibv_cq *sendCQ,struct ibv_cq *recvCQ,int port);
int DestroyQP(struct ibv_qp *qp);
int QP_Init2Rtr(struct ibv_context *contexto,struct ibv_qp *qp,int port,int remoteQPN,int destLID,int mtu,union ibv_gid gid, int gid_index);
int QP_Rtr2Rts(struct ibv_context *contexto,struct ibv_qp *qp);
int QP_Rts2Sqd(struct ibv_qp *qp);
int QP_Sqd2Rts(struct ibv_qp *qp);
int QP_Sqd2Sqd(struct ibv_context *contexto,struct ibv_qp *qp);
int pollCQ(struct ibv_cq *cq,int num,struct ibv_wc *wc);
int Recv(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey);
int Send(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey,int fence_flag,int inline_flag);
int RDMA(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey,uint64_t remoteAddr,uint32_t remoteKey,int opcode,int fence_flag,int inline_flag);
enum ibv_mtu ConvertMTUEnum(int mtu);
int ConvertEnumMTU(enum ibv_mtu mtu);
int16_t GetMaxInlineDataValue(struct ibv_context *context, struct ibv_pd *pd, int16_t requested_inline_data);
void SetMaxQP_WR(int nsend_wr, int nrecv_wr);
#endif /* _IBV_H */
