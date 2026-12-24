#include <unistd.h>
#include <arpa/inet.h>
#include <endian.h>
#include "ibv.h"

int max_send_wr = IBVX_QP_MAX_SEND_WR;	// Requested max number of outstanding Work Requests in the Send Queue
int max_recv_wr = IBVX_QP_MAX_RECV_WR;	// Requested max number of outstanding Work Requests in the Receive Queue
int16_t max_inline_data = -1;
char hostname[256];
ibvx_rdma_device rdma_device = IBVX_RDMA_UNKNOWN_DEVICE;

static void checkEnvironment(struct ibv_device_attr atributos);
static const char *ConvertGUID_str(uint64_t node_guid, char *str);
static const char *ConvertMTU_str(enum ibv_mtu mtu);
static const char *ConvertWidth_str(uint8_t width);
static const char *ConvertSpeed_str(uint8_t speed);
static const char *ConvertPort_phy_state_str(uint8_t phys_state);
static int ConvertWidth_num(uint8_t width);
static float ConvertSpeed_num(uint8_t speed);
static const char *ConvertPort_state_str(enum ibv_port_state state);
static int null_gid(union ibv_gid *gid);
static int print_all_port_gids(struct ibv_context *context, uint8_t port, int tbl_len);

#ifdef HAVE_IBV_DEVICE_TRANSPORT_TYPE
static char * ConvertEnumTransportType(enum ibv_transport_type transport)
{
        switch(transport)
        {
                case IBV_TRANSPORT_IB:    return "InfiniBand";
                case IBV_TRANSPORT_IWARP: return "iWARP";
                default:                  return "invalid transport";
        }
}
#endif

#ifdef HAVE_RoCE
static const char *ConvertLink_layer_str(uint8_t link_layer)
{
        switch (link_layer)
        {
                case IBV_LINK_LAYER_UNSPECIFIED:
                case IBV_LINK_LAYER_INFINIBAND: return "InfiniBand";
                case IBV_LINK_LAYER_ETHERNET: return "Ethernet";
                default: return "Unknown";
        }
}
#endif

static const char *Convert_rdma_device_str(ibvx_rdma_device device)
{
        switch (device)
        {
                case IBVX_RDMA_IWARP_DEVICE: return "iWARP";
                case IBVX_RDMA_IB_DEVICE: return "InfiniBand";
                case IBVX_RDMA_ROCE_DEVICE: return "RoCE";
                default: return "Unknown";
        }
}

/***********************************************************************************
 * Function: SetupContext
 * Input:
 *       Context associated with the RDMA device
 * Output:
 *       None
 * Returns:
 *       Type of the RDMA device
 * Description:
 *       Sets some values in the library
 * ************************************************************************************/
ibvx_rdma_device SetupContext(struct ibv_context *context,int port)
{
	struct ibv_device_attr atributos;
	struct ibv_device *device = context->device;

	if(gethostname(hostname, sizeof(hostname)) == -1)
        {
                perror("SetupContext(): gethostname");
                return -1;
        }

	if(GetRDMADeviceAttributes(context,&atributos) == -1)
                return -1;

	#ifdef HAVE_IBV_DEVICE_TRANSPORT_TYPE
	        if(device->transport_type == IBV_TRANSPORT_IWARP)
			rdma_device = IBVX_RDMA_IWARP_DEVICE;
		else if(device->transport_type == IBV_TRANSPORT_IB)
		{
			#ifdef HAVE_RoCE
			        struct ibv_port_attr atributosPort;

		        	if(GetPortAttributes(context,port,&atributosPort) == -1)
                			return -1;

			        if (atributosPort.link_layer == IBV_LINK_LAYER_ETHERNET)
        			        rdma_device = IBVX_RDMA_ROCE_DEVICE;
				else if (atributosPort.link_layer == IBV_LINK_LAYER_INFINIBAND)
					rdma_device = IBVX_RDMA_IB_DEVICE;
				else
				{
					rdma_device = IBVX_RDMA_UNKNOWN_DEVICE;
					fprintf(stderr,"SetupContext()->RDMA device \"%s\"->port %d: unknown link layer\n",context->device->name,port);
					return -1;
				}
	        	#else
				rdma_device = IBVX_RDMA_IB_DEVICE;
			#endif
		}
		else
		{
			rdma_device = IBVX_RDMA_UNKNOWN_DEVICE;
			fprintf(stderr,"SetupContext()->RDMA device \"%s\"->port %d: unknown transport type\n",context->device->name,port);
                	return -1;
		}
	#else
		/* My assumption is that it is very old driver that supports IB devices only */
		rdma_device = IBVX_RDMA_IB_DEVICE;
	#endif

	#ifdef DEBUG_IBV
        fprintf(stderr,"SetupContext(): RDMA device \"%s\"->port %d (%s)\n",context->device->name,port,Convert_rdma_device_str(rdma_device));
        #endif

	if(max_send_wr > atributos.max_qp_wr)
        	max_send_wr = atributos.max_qp_wr;

        if(max_recv_wr > atributos.max_qp_wr)
                max_recv_wr= atributos.max_qp_wr;

	checkEnvironment(atributos);

	return rdma_device;
}

/***********************************************************************************
* Function: OpenRDMADevice
* Input:
*	nombre		Name of the RDMA device to open
*	port		Port of the RDMA device to use
* Output:
*	None
* Returns:
*	Pointer to the context associated with the RDMA device, NULL on failure
* Description:
* 	Looks for and opens the specified RDMA device. If none is specified,
* 	it opens the first device found.
************************************************************************************/
struct ibv_context* OpenRDMADevice(char *nombre, int port)
{
	struct ibv_device **lista = NULL;
	struct ibv_device *RDMA_Device = NULL;
	struct ibv_context *contexto = NULL;
	struct ibv_device_attr atributosDevice;
	struct ibv_port_attr atributosPort;
	int i = 0;
	int num = 0;

	/* Get the RDMA devices of the host */
	if ((lista = ibv_get_device_list(&num)) == NULL)
	{	
		perror("OpenRDMADevice(): ibv_get_device_list");
		return NULL;
	}

	/* If there is no RDMA device in the host => Error */
	if (!num)
	{
		fprintf(stderr,"OpenRDMADevice(): Not found any RDMA device(s)\n");
		ibv_free_device_list(lista);
		return NULL;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr, "OpenRDMADevice(): %d RDMA device(s) found\n", num);
	#endif

	/* Look for the RDMA device to work with (if one is specified) */
	for (i = 0; i < num; i ++)
	{
     		if(nombre == NULL)
     		{
        		nombre = strdup(ibv_get_device_name(lista[i]));
			if(nombre == NULL)
			{
				perror("OpenRDMADevice(): ibv_get_device_name");
				ibv_free_device_list(lista);
				return NULL;
			}

			#ifdef DEBUG_IBV
		        fprintf(stderr,"OpenRDMADevice(): Device not specified, using the first found: \"%s\"\n", nombre);
			#endif
     		}

     		if (!strcmp(ibv_get_device_name(lista[i]), nombre))
     		{
	        	RDMA_Device = lista[i];
         		break;
     		}
	}

	/* If the specified RDMA device is not found => Error */
	if (RDMA_Device == NULL)
	{
		fprintf(stderr, "OpenRDMADevice(): The specified RDMA device \"%s\" was not found\n",nombre);
		ibv_free_device_list(lista);
		return NULL;
	}

	/*
	enum ibv_node_type {
        	IBV_NODE_UNKNOWN        = -1,
	        IBV_NODE_CA             = 1,
        	IBV_NODE_SWITCH,
	        IBV_NODE_ROUTER,
        	IBV_NODE_RNIC
	};*/
	if(RDMA_Device->node_type != IBV_NODE_CA && RDMA_Device->node_type != IBV_NODE_RNIC)
	{
		fprintf(stderr,"OpenRDMADevice(): RDMA device \"%s\" is not a valid IB/RoCE/iWARP adapter (%s)\n",nombre,ibv_node_type_str(RDMA_Device->node_type));
		return NULL;
	}

	#ifdef HAVE_IBV_DEVICE_TRANSPORT_TYPE
	if(RDMA_Device->transport_type != IBV_TRANSPORT_IB && RDMA_Device->transport_type != IBV_TRANSPORT_IWARP)
	{
		fprintf(stderr,"OpenRDMADevice(): RDMA device \"%s\" does not support IB/iWARP transport (%s)\n",nombre,ConvertEnumTransportType(RDMA_Device->transport_type));
		return NULL;
	}
	#endif

	/* Open the RDMA device */
	if ((contexto = ibv_open_device(RDMA_Device)) == NULL)
	{
		perror("OpenRDMADevice(): ibv_open_device");
		ibv_free_device_list(lista);
		return NULL;
	}

	if(GetRDMADeviceAttributes(contexto,&atributosDevice) == -1)
                return NULL;

	if(port > atributosDevice.phys_port_cnt)
	{
		fprintf(stderr,"OpenRDMADevice(): RDMA device \"%s\" has %d physical port(s) but port %d was specified\n",nombre,atributosDevice.phys_port_cnt,port);
		return NULL;
	}

	/* Check that the state of the port is IBV_PORT_ACTIVE */
	if(GetPortAttributes(contexto,port,&atributosPort) == -1)
		return NULL;

	if(atributosPort.state != IBV_PORT_ACTIVE)
	{
		fprintf(stderr,"OpenRDMADevice(): RDMA device \"%s\" does not have port number %d in ACTIVE state: %s\n",nombre,port,ConvertPort_state_str(atributosPort.state));
		return NULL;
	}

	/* Free the list of devices */
	ibv_free_device_list(lista);

	return contexto;
}

/***********************************************************************************
* Function: CloseRDMADevice
* Input:
*	contexto		Context associated with the RDMA device to close
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Closes the RDMA device and its associated context
************************************************************************************/
int CloseRDMADevice(struct ibv_context *contexto)
{
	#ifdef DEBUG_IBV
        char *temp=strdup(contexto->device->name);
	#endif

	if((ibv_close_device(contexto)) == -1)
	{
		perror("CloseRDMADevice(): ibv_close_device");
		return -1;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"CloseRDMADevice(): RDMA device \"%s\" was closed\n",temp);
	#endif

	return 0;
}

/***********************************************************************************
* Function: GetRDMADeviceAttributes
* Input:
*	contexto	Context associated with the RDMA device
* Output:
*	atributos	Attributes of the RDMA device
* Returns:
*	0 on success, -1 on failure
* Description:
*	Returns the attributes of the RDMA device
************************************************************************************/
int GetRDMADeviceAttributes(struct ibv_context *contexto,struct ibv_device_attr *atributos)
{
	if((ibv_query_device(contexto,atributos)) != 0)
	{
		perror("GetRDMADeviceAttributes(): ibv_query_device");
		return -1;
	}
	return 0;
}

/***********************************************************************************
* Function: GetPortAttributes
* Input:
*	contexto	Context associated with the RDMA device where the port is located
*	num		Physical port number (1 is the first one)
* Output:
*	atributos	Attributes of the port
* Returns:
*	0 on success, -1 on failure
* Description:
*	Returns the attributes of the port
************************************************************************************/
int GetPortAttributes(struct ibv_context *contexto,int num,struct ibv_port_attr *atributos)
{
	if((ibv_query_port(contexto,num,atributos)) != 0)
	{
		fprintf(stderr,"GetPortAttributes(): Port number: %d : ",num);
		perror("ibv_query_port");
		return -1;
	}
	return 0;
}

/***********************************************************************************
 * Function: GetGIDValue
 * Input:
 *       contexto       Context associated with the RDMA device where the port is located
 *       port           Physical port number (1 is the first one)
 *	 index		Entry in the GID table of the port
 * Output:
 *       gid            GID of the port
 * Returns:
 *       0 on success, -1 on failure
 * Description:
 *       Returns the GID of the entry "index" of the specified port
 ************************************************************************************/
int GetGIDValue(struct ibv_context *contexto,int port,int index,union ibv_gid *gid)
{
        if((ibv_query_gid(contexto,port,index,gid)) != 0)
        {
                fprintf(stderr,"GetGIDValue(): Port number: %d, Index: %d : ",port,index);
                perror("ibv_query_gid");
                return -1;
        }

        return 0;
}

int PrintQPAttributes(struct ibv_qp *qp)
{
	struct ibv_qp_attr qp_attr;
	struct ibv_qp_init_attr qp_init_attr;

	if((ibv_query_qp(qp,&qp_attr,0xffffffff,&qp_init_attr)) != 0)
        {
                perror("PrintQPAttributes(): ibv_query_qp");
                return -1;
        }
	fprintf(stderr,"QP Attributes:\n");
	fprintf(stderr,"max_send_wr %d\n",qp_attr.cap.max_send_wr);
	fprintf(stderr,"max_recv_wr %d\n",qp_attr.cap.max_recv_wr);
	fprintf(stderr,"max_inline_data %d\n",qp_attr.cap.max_inline_data);
	fprintf(stderr,"max_rd_atomic %d\n",qp_attr.max_rd_atomic);
	fprintf(stderr,"max_dest_rd_atomic %d\n",qp_attr.max_dest_rd_atomic);
	fprintf(stderr,"port_num %d\n",qp_attr.port_num);
	fprintf(stderr,"min_rnr_timer %d\n",qp_attr.min_rnr_timer);
	fprintf(stderr,"timeout %d\n",qp_attr.timeout);
	fprintf(stderr,"retry_cnt %d\n",qp_attr.retry_cnt);
	fprintf(stderr,"rnr_retry %d\n",qp_attr.rnr_retry);

        return 0;
}

/***********************************************************************************
* Function: CreatePD
* Input:
*	contexto	Context associated with the RDMA device
* Output:
*	None
* Returns:
*	Pointer to the created PD, NULL on failure
* Description:
*	Creates a Protection Domain (PD). At least one must be created
************************************************************************************/
struct ibv_pd* CreatePD(struct ibv_context *contexto)
{
	struct ibv_pd *pd = NULL;

	if((pd = ibv_alloc_pd(contexto)) == NULL)
	{
		perror("CreatePD(): ibv_alloc_pd");
		return NULL;
	}
	return pd;
}

/***********************************************************************************
* Function: DestroyPD
* Input:
*	pd		PD to free
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Frees a Protection Domain (PD). If the PD still has any object
*	associated with it, it returns an error
************************************************************************************/
int DestroyPD(struct ibv_pd *pd)
{
	if((ibv_dealloc_pd(pd)) != 0)
		return 0;
	return 0;
}

/***********************************************************************************
* Function: CreateCQ
* Input:
*	contexto	Context associated with the RDMA device
*	numCQE		MINIMUM number of entries of the CQ
* Output:
*	None
* Returns:
*	Pointer to the created CQ, NULL on failure
* Description:
*	Creates a Completion Queue (CQ) with a minimum size of numCQE. The actual size
*	of the CQ can be greater than numCQE, see the attribute cq->cqe
************************************************************************************/
struct ibv_cq* CreateCQ(struct ibv_context *contexto,int numCQE)
{
	struct ibv_cq *cq = NULL;

	if((cq = ibv_create_cq(contexto,numCQE,NULL,NULL,0)) == NULL)
	{
		fprintf(stderr,"CreateCQ(): numCQE: %d : ",numCQE);
		perror("ibv_create_cq");
		return NULL;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"Created CQ with %d CQEs (requested: %d)\n",cq->cqe,numCQE);
	#endif

	return cq;
}

/***********************************************************************************
* Function: ResizeCQ
* Input:
*	cq		CQ to resize
*	numCQE		MINIMUM number of entries of the CQ
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Resizes the CQ to a minimum of numCQE entries. The actual size
*	of the CQ can be greater than numCQE, see the attribute cq->cqe. The parameter
*	numCQE must be at least the number of pending entries that the
*	CQ currently has
************************************************************************************/
int ResizeCQ(struct ibv_cq *cq,int numCQE)
{
	if((ibv_resize_cq(cq,numCQE) != 0))
	{
		fprintf(stderr,"ResizeCQ(): numCQE: %d : ",numCQE);
		perror("ibv_resize_cq");
		return -1;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"ResizeCQ(): CQ resized with %d CQEs\n",cq->cqe);
	#endif

	return 0;
}

/***********************************************************************************
* Function: DestroyCQ
* Input:
*	cq		CQ to free
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Frees a Completion Queue (CQ). If the CQ still has any QP associated
*	it returns an error
************************************************************************************/
int DestroyCQ(struct ibv_cq *cq)
{
	if((ibv_destroy_cq(cq)) != 0)
	{
		perror("DestroyCQ(): ibv_destroy_cq");
		return -1;
	}
	return 0;
}

#define MR_ACCESS	(IBV_ACCESS_LOCAL_WRITE | IBV_ACCESS_REMOTE_READ | IBV_ACCESS_REMOTE_WRITE)

/* RegisterMR without the message: the caller may be able to do something about it (errno says why) */
struct ibv_mr* TryRegisterMR(struct ibv_pd *pd,void *address,uint32_t length)
{
	return ibv_reg_mr(pd,address,length,MR_ACCESS);
}

/***********************************************************************************
* Function: RegisterMR
* Input:
*	pd		PD that the MR will be associated with
*	address		Base memory address
*	length		Size of the MR in bytes
* Output:
*	None
* Returns:
*	Pointer to the registered memory region, NULL on failure
* Description:
*	Registers a memory region (MR) associated with a PD, and assigns it the
*	local key (lkey) and the remote key (rkey)
************************************************************************************/
struct ibv_mr* RegisterMR(struct ibv_pd *pd,void *address,uint32_t length)
{
	struct ibv_mr *mr = NULL;

	if((mr = TryRegisterMR(pd,address,length)) == NULL)
	{
		fprintf(stderr,"RegisterMR(): Length: %u bytes, Flags: 0x%x : ",length,MR_ACCESS);
		perror("ibv_reg_mr");
		return NULL;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"RegisterMR(): Registered MR with: address=%p, length=%u bytes,lkey=0x%x, rkey=0x%x, flags=0x%x\n",mr->addr,(unsigned long)mr->length,mr->lkey,mr->rkey,MR_ACCESS);
	#endif

	return mr;
}

/***********************************************************************************
* Input:
*	mr		MR to deregister
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Deregisters a previously registered memory region (MR). If the MR still has
*	any MW bound to it, it fails
************************************************************************************/
int DeregisterMR(struct ibv_mr *mr)
{
	if((ibv_dereg_mr(mr)) != 0)
	{
		perror("DeregisterMR(): ibv_dereg_mr");
		return -1;
	}

	#ifdef DEBUG_IBV
        fprintf(stderr,"DeregisterMR(): Deregistered MR with: address=%p, length=%u bytes,lkey=0x%x, rkey=0x%x\n",mr->addr,(unsigned long)mr->length,mr->lkey,mr->rkey);
        #endif

	return 0;
}

void ConfigureQP_RC(struct ibv_qp_init_attr *qp_attr, struct ibv_pd *pd, struct ibv_cq *sendCQ, struct ibv_cq *recvCQ)
{
	memset(qp_attr, 0, sizeof(struct ibv_qp_init_attr));
        /* QP type: Reliable Connection (RC) */
        qp_attr->qp_type        = IBV_QPT_RC;
        qp_attr->send_cq        = sendCQ;
        qp_attr->recv_cq        = recvCQ;
	/* sq_sig_all: The Signaling level of Work Requests that will be posted to the Send Queue in this QP. 
	   In every Work Request submitted to the Send Queue, the user must decide whether to 
	   generate a Work Completion for successful completions or not
	*/
        qp_attr->sq_sig_all     = 1;
        qp_attr->srq            = NULL;

	#ifdef HAVE_XRC
        qp_attr->xrc_domain     = NULL;
	#endif

        qp_attr->cap.max_send_wr =  max_send_wr;
        qp_attr->cap.max_recv_wr =  max_recv_wr;
        qp_attr->cap.max_send_sge = 1;
        qp_attr->cap.max_recv_sge = 1;

	if(max_inline_data < 0)
		qp_attr->cap.max_inline_data = 0;
	else
		qp_attr->cap.max_inline_data = max_inline_data;
}

/***********************************************************************************
* Function: CreateQP_RC
* Input:
*	pd		PD that the QP will be associated with
*	sendCQ		CQ that will be associated with the SQ
*	recvCQ		CQ that will be associated with the RQ
*	port		Physical port that will be associated with the QP
* Output:
*	None
* Returns:
*	Pointer to the created QP, NULL on failure
* Description:
*	Creates a Queue Pair (QP) of type RC (Reliable Connection) that generates
*	CQEs. It also moves the QP to the INIT state, so that buffers can already be
*	posted to the receive queue (RQ).
************************************************************************************/
struct ibv_qp* CreateQP_RC(struct ibv_pd *pd,struct ibv_cq *sendCQ,struct ibv_cq *recvCQ,int port)
{
	struct ibv_qp_init_attr qp_attr;
	struct ibv_qp *qp = NULL;
	struct ibv_qp_attr attr;
	int flags;

	ConfigureQP_RC(&qp_attr, pd, sendCQ, recvCQ);

	if((qp = ibv_create_qp(pd,&qp_attr)) == NULL)
	{
		perror("CreateQP_RC(): ibv_create_qp");
		return NULL;
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"CreateQP_RC(): Created QP RC, QP number=0x%x\n",qp->qp_num);
	#endif

	memset(&attr, 0, sizeof(struct ibv_qp_attr));
	/* Transition the QP from RESET to INIT */
	attr.qp_state 		= IBV_QPS_INIT;
      	attr.port_num 		= port;
      	attr.pkey_index 	= 0;
      	attr.qp_access_flags 	= IBV_ACCESS_LOCAL_WRITE | IBV_ACCESS_REMOTE_READ 
					| IBV_ACCESS_REMOTE_WRITE;

      	flags = IBV_QP_STATE | IBV_QP_PKEY_INDEX | IBV_QP_PORT | IBV_QP_ACCESS_FLAGS;

      	if ((ibv_modify_qp(qp,&attr,flags)) != 0)
      	{
		perror("CreateQP_RC(): ibv_modify_qp");
		return NULL;
      	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"CreateQP_RC(): QP RC number=0x%x, RESET->INIT\n",qp->qp_num);
	#endif
	return qp;
}

/***********************************************************************************
* Function: DestroyQP
* Input:
*	qp		QP to free
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Frees the Queue Pair (QP). It returns an error if the QP is attached to a
*	multicast group
************************************************************************************/
int DestroyQP(struct ibv_qp *qp)
{
	if((ibv_destroy_qp(qp)) != 0)
	{
		perror("DestroyQP(): ibv_destroy_qp");
		return -1;
	}
	return 0;
}

/***********************************************************************************
* Function: QP_Init2Rtr
* Input:
*	contexto	Context associated with the RDMA device
*	qp		QP to transition
*	port		Physical port associated with the QP
*	remoteQPN	Number of the remote QP
*	destLID		Destination LID
*	mtu		Maximum Transmission Unit
*	destGID		Destination GID  (mandatory for RoCE)
*	gid_index	Remote port GID index
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Moves the Queue Pair (QP) from the INIT state to the RTR (Ready To
*	Receive) state, so that buffers can already be posted to the receive queue (RQ)
************************************************************************************/
int QP_Init2Rtr(struct ibv_context *contexto,struct ibv_qp *qp,int port,int remoteQPN,int destLID,int mtu,union ibv_gid destGID, int gid_index)
{
	struct ibv_qp_attr attr;
      	int flags;
	struct ibv_device_attr atributosDevice;

	memset(&attr, 0, sizeof(struct ibv_qp_attr));

	if(GetRDMADeviceAttributes(contexto,&atributosDevice) == -1)
		return -1;

      	attr.qp_state                 = IBV_QPS_RTR;
	/* Only for QPs of type RC/UC */
      	attr.path_mtu                 = mtu;
      	attr.dest_qp_num              = remoteQPN;
      	attr.rq_psn                   = 0;

	#if defined(HAVE_OLD_OFED) || defined(HAVE_MLNX_OFED)
      	attr.max_dest_rd_atomic       = IBVX_MAX_DEST_RD_ATMOMIC;
	#else
	attr.max_dest_rd_atomic       = atributosDevice.max_res_rd_atom;
	#endif

      	attr.min_rnr_timer            = IBVX_QP_MIN_RNR_TIMER;

	/* The Address Handle (AH) describes the route to reach the remote QP */
	/* In RC/UC modes the AH is part of the QP itself */
      	attr.ah_attr.is_global        = 0;
      	attr.ah_attr.dlid             = destLID;
      	attr.ah_attr.sl               = 0;
      	attr.ah_attr.src_path_bits    = 0;
	/* Physical port used to reach the destination LID */
      	attr.ah_attr.port_num         = port;

	#ifdef HAVE_RoCE
	struct ibv_port_attr atributosPort;

        if(GetPortAttributes(contexto,port,&atributosPort) == -1)
                return -1;

	if(rdma_device == IBVX_RDMA_ROCE_DEVICE)
	{
		if (gid_index<0)
		{
			fprintf(stderr,"QP_Init2Rtr(): GID index %d\n",gid_index);
			return .1;
		}

        	attr.ah_attr.grh.traffic_class = 0;
		attr.ah_attr.is_global = 1;
		attr.ah_attr.grh.hop_limit = 1;
		attr.ah_attr.grh.dgid = destGID;
		attr.ah_attr.grh.sgid_index = gid_index;
	}
	#endif

      	flags = IBV_QP_STATE | IBV_QP_AV | IBV_QP_PATH_MTU | IBV_QP_DEST_QPN |
           IBV_QP_RQ_PSN | IBV_QP_MAX_DEST_RD_ATOMIC | IBV_QP_MIN_RNR_TIMER;

      	if ((ibv_modify_qp(qp,&attr,flags)) != 0)
      	{
		perror("QP_Init2Rtr(): ibv_modify_qp");
		return -1;        	
      	}

	#ifdef DEBUG_IBV
	char gid[33];
	inet_ntop(AF_INET6, &destGID, gid, sizeof gid);
	fprintf(stderr,"QP_Init2Rtr(): QP number=0x%x, INIT->RTR, remoteQPN=0x%x, destLID %d, destGID %s, GID index %d\n",qp->qp_num,remoteQPN,destLID,gid,gid_index);
	#endif

      	return 0;
}

/***********************************************************************************
* Function: QP_Rtr2Rts
* Input:
*	contexto	Context associated with the RDMA device
*	qp		QP to transition
* Output:
*	None
* Returns:
*	0 on success, -1 on failure
* Description:
*	Moves the Queue Pair (QP) from the RTR state to the RTS (Ready To
*	Send) state, so that the QP is ready to communicate
************************************************************************************/
int QP_Rtr2Rts(struct ibv_context *contexto,struct ibv_qp *qp)
{
	struct ibv_qp_attr attr;
     	int flags;
	struct ibv_device_attr device;

	memset(&attr, 0, sizeof(struct ibv_qp_attr));

	if(GetRDMADeviceAttributes(contexto,&device) == -1)
		return -1;

     	attr.qp_state       = IBV_QPS_RTS;
     	attr.timeout        = IBVX_QP_TIMEOUT;
     	attr.retry_cnt      = IBVX_QP_RETRY_COUNT;
     	attr.rnr_retry      = IBVX_QP_RNR_RETRY_COUNT;
     	attr.sq_psn         = 0;
     	attr.max_rd_atomic  = device.max_qp_rd_atom;


     	flags = IBV_QP_STATE | IBV_QP_TIMEOUT | IBV_QP_RETRY_CNT |
          	IBV_QP_RNR_RETRY | IBV_QP_SQ_PSN | IBV_QP_MAX_QP_RD_ATOMIC;

     	if ((ibv_modify_qp(qp,&attr,flags)) != 0)
     	{
		perror("QP_Rtr2Rts(): ibv_modify_qp");
		return -1;
     	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"QP_Rtr2Rts(): QP number=0x%x, RTR->RTS\n",qp->qp_num);
	#endif

	return 0;
}

int QP_Rts2Sqd(struct ibv_qp *qp)
{
	struct ibv_qp_attr attr;
        int flags;

	memset(&attr, 0, sizeof(struct ibv_qp_attr));

        attr.qp_state = IBV_QPS_SQD;

        flags = IBV_QP_STATE;

        if ((ibv_modify_qp(qp,&attr,flags)) != 0)
        {
                perror("QP_Rts2Sqd(): ibv_modify_qp");
                return -1;
        }

	#ifdef DEBUG_IBV
        fprintf(stderr,"QP_Rts2Sqd(): QP number=0x%x, RTS->SQD\n",qp->qp_num);
        #endif

	return 0;
}

int QP_Sqd2Rts(struct ibv_qp *qp)
{
        struct ibv_qp_attr attr;
        int flags;

        memset(&attr, 0, sizeof(struct ibv_qp_attr));

        attr.qp_state = IBV_QPS_RTS;

        flags = IBV_QP_STATE;

        if ((ibv_modify_qp(qp,&attr,flags)) != 0)
        {
                perror("QP_Sqd2Rts(): ibv_modify_qp");
                return -1;
        }

	#ifdef DEBUG_IBV
        fprintf(stderr,"QP_Sqd2Rts(): QP number=0x%x, SQD->RTS\n",qp->qp_num);
        #endif

	return 0;
}

int QP_Sqd2Sqd(struct ibv_context *contexto,struct ibv_qp *qp)
{
	struct ibv_qp_attr attr;
        int flags;
	struct ibv_device_attr atributosDevice;

	memset(&attr, 0, sizeof(struct ibv_qp_attr));

	if(GetRDMADeviceAttributes(contexto,&atributosDevice) == -1)
                return -1;

	attr.min_rnr_timer	= IBVX_QP_MIN_RNR_TIMER;
        attr.timeout        	= IBVX_QP_TIMEOUT;
        attr.retry_cnt      	= IBVX_QP_RETRY_COUNT;
        attr.rnr_retry      	= IBVX_QP_RNR_RETRY_COUNT;

        flags = IBV_QP_TIMEOUT | IBV_QP_RETRY_CNT |
                IBV_QP_RNR_RETRY | IBV_QP_MIN_RNR_TIMER;

	/* Some HCAs get "Operation not permitted" error in this transition */
	if ((ibv_modify_qp(qp,&attr,flags)) != 0)
	{
                perror("QP_Sqd2Sqd(): ibv_modify_qp");
                return -1;
        }

	#ifdef DEBUG_IBV
        fprintf(stderr,"QP_Sqd2Sqd(): QP number=0x%x, SQD->SQD\n",qp->qp_num);
        #endif

	return 0;
}

/***********************************************************************************
* Function: pollCQ
* Input:
*	cq		CQ to poll
*	num		Maximum number of CQEs to get from the CQ
* Output:
*	wc		Array of CQEs
* Returns:
*	Number of CQEs returned on success, -1 on failure
* Description:
*	Gets at most num Completion Queue Entries (CQEs) from the Completion
*	Queue (CQ), and returns them in wc. If any CQE obtained from the CQ is erroneous
*	it returns an error
************************************************************************************/
int pollCQ(struct ibv_cq *cq,int num,struct ibv_wc *wc)
{
	int cqe;
	int i;

	cqe = ibv_poll_cq(cq,num,wc);

	if (cqe < 0)
	{
		perror("pollCQ(): ibv_poll_cq");
		return -1;
	}
	
	/* CQ vacia */
	if (cqe == 0)
		return 0;

	for(i=0;i<cqe;i++)
	{
		if(wc[i].status !=  IBV_WC_SUCCESS)
		{
			fprintf(stderr,"pollCQ(): CQE error, wr_id=0x%lx, wc_status=%d (%s), vendor_err=0x%x, opcode=0x%x, Local QP number=0x%x, Source LID=%d\n",(unsigned long)wc[i].wr_id,wc[i].status,ibv_wc_status_str(wc[i].status),wc[i].vendor_err,wc[i].opcode,wc[i].qp_num,wc[i].slid);
			return -1;
		}
		#ifdef DEBUG_IBV
		fprintf(stderr,"pollCQ(): CQE %d: wr_id=0x%lx, wc_status=%d (%s), vendor_err=0x%x, opcode=0x%x, Local QP number=0x%x, Source LID=%d\n",i,(unsigned long)wc[i].wr_id,wc[i].status,ibv_wc_status_str(wc[i].status),wc[i].vendor_err,wc[i].opcode,wc[i].qp_num,wc[i].slid);
		if(wc[i].opcode==IBV_WC_RECV)
			fprintf(stderr,"pollCQ(): CQE %d is RECV\n",i);
		if(wc[i].opcode==IBV_WC_SEND)
			fprintf(stderr,"pollCQ(): CQE %d is SEND\n",i);
		if(wc[i].opcode==IBV_WC_RDMA_WRITE)
			fprintf(stderr,"pollCQ(): CQE %d is RDMA WRITE\n",i);
		#endif
	}

	#ifdef DEBUG_IBV
	fprintf(stderr,"pollCQ(): %d CQEs were pulled from CQ\n",cqe);
	#endif
	return cqe;
}

/***********************************************************************************
* Function: Recv
* Input:
*	qp		QP where the WR is posted (to its RQ)
*	buffer		Address of the receive buffer
*	size		Size of the buffer in bytes
*	id		ID assigned to the WR
*	localKey	Local key
* Output:
*	None
* Returns:
*	0 on success, -1 on error
* Description:
*	Posts to the Receive Queue (RQ) of the Queue Pair (QP) qp a WR with the
*	receive buffer of size bytes
************************************************************************************/
int Recv(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey)
{
	struct ibv_recv_wr *bad_wr = NULL;
	struct ibv_recv_wr wr;
	struct ibv_sge sge;

      	sge.addr = (uint64_t) buffer;
      	sge.length = size;
      	sge.lkey = localKey;

      	wr.next = NULL;
      	wr.wr_id = id;
      	wr.sg_list = &sge;
      	wr.num_sge = 1;

	#ifdef DEBUG_IBV
	fprintf(stderr,"Recv(): WR Recv with id=0x%lx,size=%u,lkey=0x%x was sent to QP num=0x%x\n",(unsigned long)id,size,localKey,qp->qp_num);
	#endif

    	if ((ibv_post_recv(qp,&wr,&bad_wr)) != 0)
      	{
		perror("Recv(): ibv_post_recv");
		return -1;
	}

      	return 0;
}

/***********************************************************************************
* Function: Send
* Input:
*	qp		QP where the WR is posted (to its SQ)
*	buffer		Address of the send buffer
*	size		Size of the buffer in bytes
*	id		ID assigned to the WR
*	localKey	Local key
*	fence_flag	IBVX_FLAG_SEND_FENCE sets the flag IBV_SEND_FENCE (IBVX_FLAG_SEND_NO_FENCE does not)
*	inline_flag	IBVX_FLAG_SEND_INLINE sets the flag IBV_SEND_INLINE (IBVX_FLAG_SEND_NO_INLINE does not)
* Output:
*	None
* Returns:
*	0 on success, -1 on error
* Description:
*	Posts to the Send Queue (SQ) of the Queue Pair (QP) qp a SEND WR with the
*	buffer of size bytes
************************************************************************************/
int Send(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey,int fence_flag,int inline_flag)
{
	struct ibv_send_wr wr;
      	struct ibv_sge sge;
      	struct ibv_send_wr *bad_wr = NULL;
  
      	sge.addr = (uint64_t) buffer;
      	sge.length = size;
      	sge.lkey = localKey;

      	wr.next = NULL;
      	wr.wr_id = id;
      	wr.sg_list = &sge;
      	wr.num_sge = 1;
      	wr.opcode = IBVX_OP_SEND;
        /* IBVX_FLAG_SEND_SIGNALED: Completion notification indicator. Only valid if the Queue Pair 
 	was created with sq_sig_all = 0. */
	wr.send_flags = IBVX_FLAG_SEND_SIGNALED;

	if(inline_flag == IBVX_FLAG_SEND_INLINE)
	/* The buffers used by a WR can only be safely reused after the WR has been fully executed and a
	WCE has been retrieved from the corresponding CQ. However, if the IBV_SEND_INLINE flag
	was set, the buffer can be reused immediately after the call returns. */
		wr.send_flags |= IBVX_FLAG_SEND_INLINE;

	/*if(fence_flag == IBVX_FLAG_SEND_FENCE)
        Fence indicator. If the fence indicator is set, then all prior
        RDMA Read and Atomic Work Requests on the same queue must
        be completed before starting to process this Work Request.
        The Fence indicator only has an effect with the Reliable Connection
        and Reliable Datagram transport services.
                wr.send_flags |= IBVX_FLAG_SEND_FENCE;*/

	#ifdef DEBUG_IBV
	if(inline_flag == IBVX_FLAG_SEND_INLINE)
		fprintf(stderr,"Send(): WR INLINE Send with id=0x%lx,size=%u,lkey=0x%x was sent QP num=0x%x\n",(unsigned long)id,size,localKey,qp->qp_num);
	else
		fprintf(stderr,"Send(): WR Send with id=0x%lx,size=%u,lkey=0x%x was sent QP num=0x%x\n",(unsigned long)id,size,localKey,qp->qp_num);
	#endif

      	if((ibv_post_send(qp, &wr, &bad_wr)) != 0)
        {
		perror("Send(): ibv_post_send");

		if(inline_flag == IBVX_FLAG_SEND_INLINE)
                	fprintf(stderr,"Send(): WR INLINE Send with id=0x%lx,size=%u,lkey=0x%x was sent QP num=0x%x\n",(unsigned long)id,size,localKey,qp->qp_num);
        	else
                	fprintf(stderr,"Send(): WR Send with id=0x%lx,size=%u,lkey=0x%x was sent QP num=0x%x\n",(unsigned long)id,size,localKey,qp->qp_num);

		return -1;
	}
	
	return 0;
}

/***********************************************************************************
* Function: RDMA
* Input:
*	qp		QP where the WR is posted (to its SQ)
*	buffer		Address of the send/receive buffer
*	size		Size of the buffer in bytes
*	id		ID assigned to the WR
*	localKey	Local key
*	remoteAddr	Remote virtual address to read/write
*	remoteKey	Remote key
*	opcode		IBVX_OP_RDMA_WRITE or IBVX_OP_RDMA_READ
*       fence_flag      IBVX_FLAG_SEND_FENCE sets the flag IBV_SEND_FENCE (IBVX_FLAG_SEND_NO_FENCE does not)
*       inline_flag     IBVX_FLAG_SEND_INLINE sets the flag IBV_SEND_INLINE (IBVX_FLAG_SEND_NO_INLINE does not)
* Output:
*	None
* Returns:
*	0 on success, -1 on error
* Description:
*	Posts to the Send Queue (SQ) of the Queue Pair (QP) qp an RDMA WR with the
*	buffer of size bytes, which will be written/read by RDMA to/from the address
*	given by remoteAddr.
************************************************************************************/
int RDMA(struct ibv_qp *qp,void *buffer,uint32_t size,uint64_t id,uint32_t localKey,uint64_t remoteAddr,uint32_t remoteKey,int opcode,int fence_flag,int inline_flag)
{
	struct ibv_send_wr wr;
      	struct ibv_sge sge;
      	struct ibv_send_wr *bad_wr = NULL;

      	sge.addr = (uint64_t) buffer;
      	sge.length = size;
      	sge.lkey = localKey;

      	wr.next = NULL;
      	wr.wr_id = id;
      	wr.sg_list = &sge;
      	wr.num_sge = 1;
      	wr.opcode = opcode;
	wr.wr.rdma.remote_addr = remoteAddr;
	wr.wr.rdma.rkey = remoteKey;
        /* IBVX_FLAG_SEND_SIGNALED: Completion notification indicator. Only valid if the Queue Pair 
 	was created with sq_sig_all = 0. */
	wr.send_flags = IBVX_FLAG_SEND_SIGNALED;

	/* INLINE and FENCE FLAGS are currently ignored */

	#ifdef DEBUG_IBV
	if(opcode == IBVX_OP_RDMA_WRITE)
		fprintf(stderr,"RDMA(): WR RDMA WRITE with id=0x%lx,size=%u,lkey=0x%x,rkey=0x%x,remoteAddr=0x%lx was sent QP num=0x%x\n",(unsigned long)id,size,localKey,remoteKey,(unsigned long)remoteAddr,qp->qp_num);
	else
		fprintf(stderr,"RDMA(): WR RDMA READ with id=0x%lx,size=%u,lkey=0x%x,rkey=0x%x,remoteAddr=0x%lx was sent QP num=0x%x\n",(unsigned long)id,size,localKey,remoteKey,(unsigned long)remoteAddr,qp->qp_num);
	#endif

      	if((ibv_post_send(qp, &wr, &bad_wr)) != 0)
        {
		perror("RDMA(): ibv_post_send");
		return -1;
	}
	
	return 0;
}

static void checkEnvironment(struct ibv_device_attr atributos)
{
	char *env = NULL;

	env = getenv("IBVX_MAX_SEND_WR");

        if(env)
        {
                int val = atoi(env);
                if(val < IBVX_QP_MAX_SEND_WR_MIN || val > atributos.max_qp_wr)
                {
			#ifdef DEBUG_IBV
                        fprintf(stderr,"Invalid IBVX_MAX_SEND_WR specified: %d. It was changed to default value: %d\n",val,IBVX_QP_MAX_SEND_WR);
			#endif
                }
                else
                        max_send_wr = val;
        }
	else
	{
		/* Check the value again in case it was specified in the configuration file */
		if(max_send_wr < IBVX_QP_MAX_SEND_WR_MIN || max_send_wr > atributos.max_qp_wr)
                {
                        #ifdef DEBUG_IBV
                        fprintf(stderr,"Invalid IBVX_MAX_SEND_WR specified: %d. It was changed to default value: %d\n",max_send_wr,IBVX_QP_MAX_SEND_WR);
                        #endif
			max_send_wr = IBVX_QP_MAX_SEND_WR;
                }
	}

        env = getenv("IBVX_MAX_RECV_WR");

        if(env)
        {
                int val = atoi(env);
                if(val < IBVX_QP_MAX_RECV_WR_MIN || val > atributos.max_qp_wr)
                {
                        #ifdef DEBUG_IBV
                        fprintf(stderr,"Invalid IBVX_MAX_RECV_WR specified: %d. It was changed to default value: %d\n",val,IBVX_QP_MAX_RECV_WR);
                        #endif
                }
                else
                        max_recv_wr = val;
        }
        else
        {
                /* Check the value again in case it was specified in the configuration file */
                if(max_recv_wr < IBVX_QP_MAX_RECV_WR_MIN || max_recv_wr > atributos.max_qp_wr)
                {
                        #ifdef DEBUG_IBV
                        fprintf(stderr,"Invalid IBVX_MAX_RECV_WR specified: %d. It was changed to default value: %d\n",max_recv_wr,IBVX_QP_MAX_RECV_WR);
                        #endif
                        max_recv_wr = IBVX_QP_MAX_RECV_WR;
                }
        }

	#ifdef DEBUG_IBV
        fprintf(stderr,"checkEnvironment(): max_send_wr %d, max_recv_wr %d\n",max_send_wr,max_recv_wr);
	#endif 
}

enum ibv_mtu ConvertMTUEnum(int mtu)
{
        switch(mtu)
        {
                case 256:       return IBV_MTU_256;
                case 512:       return IBV_MTU_512;
                case 1024:      return IBV_MTU_1024;
                case 2048:      return IBV_MTU_2048;
                case 4096:      return IBV_MTU_4096;
                default:
                {
                	fprintf(stderr,"ConvertMTUEnum(): Error converting mtu\n");
                        return -1;
                }
        }
        return -1;
}

int ConvertEnumMTU(enum ibv_mtu mtu)
{
        switch(mtu)
        {
                case IBV_MTU_256:    return 256;
                case IBV_MTU_512:    return 512;
                case IBV_MTU_1024:   return 1024;
                case IBV_MTU_2048:   return 2048;
                case IBV_MTU_4096:   return 4096;
                default:
                {
                	fprintf(stderr,"ConvertEnumMTU(): Error converting mtu\n");
                        return -1;
                }
        }
        return -1;
}

static const char *ConvertMTU_str(enum ibv_mtu mtu)
{
	switch (mtu)
	{
		case IBV_MTU_256:  return "256";
		case IBV_MTU_512:  return "512";
		case IBV_MTU_1024: return "1024";
		case IBV_MTU_2048: return "2048";
		case IBV_MTU_4096: return "4096";
		default:           return "invalid MTU";
	}
}

static const char *ConvertGUID_str(uint64_t node_guid, char *str)
{
	node_guid = be64toh(node_guid);
	sprintf(str, "%04x:%04x:%04x:%04x",
		(unsigned) (node_guid >> 48) & 0xffff,
		(unsigned) (node_guid >> 32) & 0xffff,
		(unsigned) (node_guid >> 16) & 0xffff,
		(unsigned) (node_guid >>  0) & 0xffff);
	return str;
}

static const char *ConvertWidth_str(uint8_t width)
{
	switch (width)
	{
		case 1:  return "1X";
		case 2:  return "4X";
		case 4:  return "8X";
		case 8:  return "12X";
		default: return "invalid width";
	}
}

static int ConvertWidth_num(uint8_t width)
{
        switch (width)
        {
                case 1:  return 1;
                case 2:  return 4;
                case 4:  return 8;
                case 8:  return 12;
                default: return 0;
        }
}

static const char *ConvertSpeed_str(uint8_t speed)
{
	switch (speed)
	{
		case 1:  return "SDR";
		case 2:  return "DDR";
		case 4:  return "QDR";
		case 8:  return "FDR10";
		case 16: return "FDR";
		case 32: return "EDR";
		default: return "invalid speed";
	}
}

static float ConvertSpeed_num(uint8_t speed)
{
        switch (speed)
        {
                case 1:  return 2.5; //SDR
                case 2:  return 5.0; //DDR
                case 4:  return 10.0; //QDR
                case 8:  return 10.3125; //FDR10
                case 16: return 14.0625; //FDR
                case 32: return 25.78125; //EDR
                default: return 0;
        }
}

static const char *GetEncoding(uint8_t speed)
{
	switch (speed)
	{
		case 1:  //SDR
                case 2:  //DDR
                case 4:  return "8b/10b"; //QDR
                case 8:  //FDR10
                case 16: //FDR
                case 32: return "64b/66b"; //EDR
                default: return "invalid encoding";
	}
}

static float GetEncodingFactor(uint8_t speed)
{
        switch (speed)
        {
                case 1:  //SDR
                case 2:  //DDR
                case 4:  return 0.8;; //QDR
                case 8:  //FDR10
                case 16: //FDR
                case 32: return 0.96969697; //EDR
                default: return 0;
        }
}

static const char *ConvertPort_phy_state_str(uint8_t phys_state)
{
	switch (phys_state)
	{
		case 1:  return "SLEEP";
		case 2:  return "POLLING";
		case 3:  return "DISABLED";
		case 4:  return "PORT_CONFIGURATION TRAINNING";
		case 5:  return "LINK_UP";
		case 6:  return "LINK_ERROR_RECOVERY";
		case 7:  return "PHY TEST";
		default: return "invalid physical state";
	}
}

static const char *ConvertPort_state_str(enum ibv_port_state state)
{
	switch (state)
	{
		case IBV_PORT_NOP:    return "NOP";
		case IBV_PORT_DOWN:   return "DOWN";
		case IBV_PORT_INIT:   return "INIT";
		case IBV_PORT_ARMED:  return "ARMED";
		case IBV_PORT_ACTIVE: return "ACTIVE";
		case IBV_PORT_ACTIVE_DEFER: return "ACTIVE_DEFER";
		default:              return "invalid state";
	}
}

static int null_gid(union ibv_gid *gid)
{
	return !(gid->raw[8] | gid->raw[9] | gid->raw[10] | gid->raw[11] |
		 gid->raw[12] | gid->raw[13] | gid->raw[14] | gid->raw[15]);
}

static int print_all_port_gids(struct ibv_context *context, uint8_t port, int tbl_len)
{
	union ibv_gid gid;
	int i;

	for (i = 0; i < tbl_len; i++)
	{
		if(GetGIDValue(context,port,i,&gid) == -1)
			return -1;

		if (!null_gid(&gid))
			fprintf(stderr,"\t\tGID[%3d]:\t%04x:%04x:%04x:%04x:%04x:%04x:%04x:%04x\n",
			       i,
			       ntohs(*((uint16_t *) gid.raw + 0)),
			       ntohs(*((uint16_t *) gid.raw + 1)),
			       ntohs(*((uint16_t *) gid.raw + 2)),
			       ntohs(*((uint16_t *) gid.raw + 3)),
			       ntohs(*((uint16_t *) gid.raw + 4)),
			       ntohs(*((uint16_t *) gid.raw + 5)),
			       ntohs(*((uint16_t *) gid.raw + 6)),
			       ntohs(*((uint16_t *) gid.raw + 7)));
	}
	return 0;
}

/*
 * Reads a sysfs file of the RDMA device into buf, without the trailing newline.
 * It replaces ibv_read_sysfs_file(), which is a private function of libibverbs.
 * Returns the number of bytes read or -1.
 */
static int readSysfsFile(const char *dir, const char *file, char *buf, size_t size)
{
	char path[IBV_SYSFS_PATH_MAX + 64];
	FILE *f;
	size_t len;

	snprintf(path, sizeof(path), "%s/%s", dir, file);

	if((f = fopen(path, "r")) == NULL)
		return -1;

	len = fread(buf, 1, size - 1, f);
	fclose(f);

	if(len > 0 && buf[len - 1] == '\n')
		len--;

	buf[len] = '\0';
	return (int) len;
}

int printDeviceInfo(struct ibv_context *context, int port)
{
	char buf[256];
	struct ibv_device_attr atributosDevice;
	struct ibv_port_attr atributosPort;

	if(context == NULL)
		return 0;

	if(GetRDMADeviceAttributes(context,&atributosDevice) == -1)
                return -1;

	if(GetPortAttributes(context,port,&atributosPort) == -1)
                return -1;

        fprintf(stderr,"%s->Using RDMA %s device \"%s\" (port %d):\n",hostname,Convert_rdma_device_str(rdma_device),context->device->name,port);

        if (readSysfsFile(context->device->ibdev_path, "board_id", buf, sizeof buf) > 0)
                fprintf(stderr,"\tBoard ID:\t\t%s\n",buf);

	fprintf(stderr,"\tVendor ID:\t\t0x%04X\n", atributosDevice.vendor_id);
	fprintf(stderr,"\tVendor part ID:\t\t%d\n", atributosDevice.vendor_part_id);

 	if (strlen(atributosDevice.fw_ver))
                fprintf(stderr,"\tFirmware Version:\t%s\n", atributosDevice.fw_ver);

	fprintf(stderr,"\tHardware_version:\t0x%X\n", atributosDevice.hw_ver);
	fprintf(stderr,"\tNode GUID:\t\t%s\n", ConvertGUID_str(atributosDevice.node_guid,buf));
	fprintf(stderr,"\tSystem Image GUID:\t%s\n", ConvertGUID_str(atributosDevice.sys_image_guid,buf));

	#ifdef HAVE_IBV_DEVICE_TRANSPORT_TYPE
        fprintf(stderr,"\tTransport Layer:\t%s\n",ConvertEnumTransportType(context->device->transport_type));
	#endif

        fprintf(stderr,"\tNumber of ports:\t%d\n",atributosDevice.phys_port_cnt);
        fprintf(stderr,"\tPort: \t\t\t%d\n",port);

        fprintf(stderr,"\t\tState:\t\t%s\n",ConvertPort_state_str(atributosPort.state));
        fprintf(stderr,"\t\tPhysical state:\t%s\n",ConvertPort_phy_state_str(atributosPort.phys_state));
	#ifdef HAVE_RoCE
        fprintf(stderr,"\t\tLink Layer:\t%s\n", ConvertLink_layer_str(atributosPort.link_layer));
        #endif
        fprintf(stderr,"\t\tMax MTU:\t%s\n",ConvertMTU_str(atributosPort.max_mtu));
        fprintf(stderr,"\t\tActive MTU:\t%s\n",ConvertMTU_str(atributosPort.active_mtu));

	if(rdma_device == IBVX_RDMA_IB_DEVICE || rdma_device == IBVX_RDMA_UNKNOWN_DEVICE)
	{
        	fprintf(stderr,"\t\tActive Speed:\t%.2f Gbps (%s)\n",ConvertSpeed_num(atributosPort.active_speed),ConvertSpeed_str(atributosPort.active_speed));
		fprintf(stderr,"\t\tActive Width:\t%s\n",ConvertWidth_str(atributosPort.active_width));
	        fprintf(stderr,"\t\tSignaling Rate:\t%.2f Gbps\n",ConvertWidth_num(atributosPort.active_width)*ConvertSpeed_num(atributosPort.active_speed));
	 	fprintf(stderr,"\t\tEncoding:\t%s\n",GetEncoding(atributosPort.active_speed));
	        fprintf(stderr,"\t\tData Rate:\t%.2f Gbps\n",ConvertWidth_num(atributosPort.active_width)*ConvertSpeed_num(atributosPort.active_speed)*GetEncodingFactor(atributosPort.active_speed));
	}
	else if(rdma_device == IBVX_RDMA_ROCE_DEVICE)
		fprintf(stderr,"\t\tData Rate:\t%.2f Gbps\n",ConvertWidth_num(atributosPort.active_width)*ConvertSpeed_num(atributosPort.active_speed));
	else if(rdma_device == IBVX_RDMA_IWARP_DEVICE)
		fprintf(stderr,"\t\tData Rate:\t10.00 Gbps\n");
	
	fprintf(stderr,"\t\tSM lid:\t\t%d\n",atributosPort.sm_lid);
        fprintf(stderr,"\t\tPort lid:\t%d\n",atributosPort.lid);
        
	if(print_all_port_gids(context, port, atributosPort.gid_tbl_len) == -1)
		return -1;

	return 0;
}

int16_t GetMaxInlineDataValue(struct ibv_context *context, struct ibv_pd *pd, int16_t requested_inline_data)
{
        struct ibv_qp *qp = NULL;
	struct ibv_cq *cq = NULL;
        struct ibv_qp_init_attr init_attr;

	if(rdma_device == IBVX_RDMA_IWARP_DEVICE)
	{
		if (requested_inline_data == 0)
			max_inline_data = IBVX_IWARP_INLINE_SIZE;
		else
			max_inline_data = requested_inline_data;

		return max_inline_data;
	}

	/* Dummy CQ */
	cq = ibv_create_cq(context, 1, NULL, NULL, 0);
	if(cq == NULL)
	{
		max_inline_data = -1;
		return max_inline_data;
	}
		
	/* Setup the QP attributes */
	memset(&init_attr, 0, sizeof(struct ibv_qp_init_attr));
        init_attr.qp_type = IBV_QPT_RC;
        init_attr.send_cq = cq;
        init_attr.recv_cq = cq;
	init_attr.sq_sig_all = 1;
        init_attr.srq = NULL;
	#ifdef HAVE_XRC
        init_attr.xrc_domain     = NULL;
        #endif
        init_attr.cap.max_send_sge = 1;
        init_attr.cap.max_recv_sge = 1;
        init_attr.cap.max_send_wr = 1;
        init_attr.cap.max_recv_wr = 1;

	if (requested_inline_data == 0)
	        /* Autoselect: Loop over max_inline values; just check powers of 2 --that's good enough */
        	init_attr.cap.max_inline_data = max_inline_data = 1 << 11;	//2K
	else
		init_attr.cap.max_inline_data = max_inline_data = requested_inline_data;

        while (max_inline_data > 0)
	{
		qp = ibv_create_qp(pd, &init_attr);

            	if (qp != NULL)
                	break;

            	max_inline_data >>= 1;
		init_attr.cap.max_inline_data = max_inline_data;
        }

        if (qp != NULL)
	{
		if (requested_inline_data == 0 || requested_inline_data > max_inline_data)
			max_inline_data = init_attr.cap.max_inline_data;

		ibv_destroy_qp(qp);
	}
	else 
            max_inline_data = -1;

	/* Destroy the temp CQ */
	ibv_destroy_cq(cq);

	#ifdef DEBUG_IBV
	fprintf(stderr,"CalculateMaxInlineData: requested_inline_data %d, max_inline_data %d\n", requested_inline_data, max_inline_data);
	#endif

	return max_inline_data;
}

void SetMaxQP_WR(int nsend_wr, int nrecv_wr)
{
	max_send_wr = nsend_wr;
	max_recv_wr = nrecv_wr;
}
