#include "ibv.h"
#include "ibvx_priv.h"
#include "ibvx.h"
#include "rdma_cm.h"
#include "IBVBufferPool.h"
#include "IBVBufferCache.h"
#include "IBVRequestList.h"
#include "utils.h"

extern int errno;

/* Configuration file for IBVX library */
const char *CONFIGURATION_FILE = "/etc/ibvx.conf";

uint16_t nprocs = 0;			/* Number of processes */
uint16_t rank = 0;			/* Process rank */
int rndv_threshold = 0;			/* Rendezvous Threshold */
int init_port = 0;			/* Initial listen port */
int ibvx_init = 0;			/* IBVX_Init method */
char *TCP_INIT_V1 = "TCP_V1";		/* IBVX_Init TCP method (version 1) */
char *TCP_INIT_V2 = "TCP_V2";		/* IBVX_Init TCP method (version 2) */
char *TCP_INIT_V3 = "TCP_V3";		/* IBVX_Init TCP method (version 3) */
char *RDMA_CM_INIT = "RDMA_CM";		/* IBVX_Init RDMA_CM method */
extern ibvx_rdma_device rdma_device;	/* RDMA device type, defined in ibv.c */
char *rdma_device_name = NULL;		/* RDMA device name */
int print_rdma_device_info = 0;	/* Print info about the RDMA device */
int ib_port = IBVX_PORT_DEFAULT;	/* IB port number */
int ib_port_mtu = IBVX_PORT_MTU_DEFAULT;	/* IB port mtu */
int ib_port_gid_index = 0;		/* Local IB port GID index */
int *ports = NULL;			/* TCP/RDMA_CM Listen ports */
char **process = NULL;			/* DNS processes names */
struct ibv_qp **qps = NULL;		/* Queue Pairs list */
struct ibv_pd *pd = NULL;		/* Protection Domain */
struct ibv_context *context = NULL;	/* IBV context */
struct ibv_cq *cq = NULL;		/* Completion Queue */
struct ibv_device_attr atributosRDMA;	/* RDMA device attributes */
struct ibv_port_attr atributosPort;	/* Port attributes */
struct rdma_event_channel *event_channel = NULL;	/* Event channel for RDMA_CM */
struct rdma_cm_id *socketListener = NULL;		/* RDMA server socket */
IBV_RDMA_CM_Conn_Data *connectionData = NULL;		/* RDMA_CM connection data */
IBVRequestList requestSendList;		/* Pending send request list */
IBVRequestList requestRecvList;		/* Pending reception request list */
IBVBufferCache RDMACache;		/* Cache of registered buffers */
int ibvx_connect_timeout = IBVX_CONNECT_TIMEOUT_DEFAULT;	/* Seconds to wait for a TCP connection in IBV_Init */
int ibvx_rcache = 1;		/* Activate the cache of registered buffers */
PoolBuffers poolEnvio;			/* Pool of pre-pinned fixed size buffers for sending in Eager protocol */
PoolBuffers poolControl;		/* Pool of small pre-pinned buffers for control messages, if the device cannot send them inline */
int buffers_control_num = IBVX_BUFFERS_CONTROL_DEFAULT;	/* Size of that pool (0: none) */
static int controlPool = 0;		/* It has been created */
PoolBuffers *poolRecepcion = NULL;	/* Pool of pre-pinned fixed size buffers for receiving in Eager protocol */
int buffers_send_num = IBVX_BUFFERS_SEND_DEFAULT;	/* Pool size for sending */
int buffers_recv_num = IBVX_BUFFERS_RECV_AUTO;	/* Pool size for receiving (per peer): fixed, or 0 to compute it from the memory budget */
int buffers_recv_min = IBVX_BUFFERS_RECV_MIN_DEFAULT;	/* Limits of the computed size */
int buffers_recv_max = IBVX_BUFFERS_RECV_MAX_DEFAULT;
int memory_budget_mb = IBVX_MEMORY_BUDGET_DEFAULT;	/* Registered memory for the pools of buffers (MiB) */
int16_t max_inline_data_value = 0;	/* Max inline data in bytes (0 = autoselect, negative = no inline) */
static void freeCopyPool(void);
int *nsend_wr = NULL;			/* Number of outstanding WRs in the Send queue (per QP) */ 
int max_nsend_wr = 0;			/* Max number of outstanding WRs in the Send Queue */
int max_nrecv_wr = 0;                   /* Max number of outstanding WRs in the Receive Queue */

/* Auxiliary Functions */
int checkCQ(int num);
static inline IBV_Buffer* GetSendBuffer(uint32_t size, int *inline_flag);
static inline int GetSendWR(uint16_t rankDst);
static inline int manageLocalComunication(IBV_Request *request);
static inline int Rndzv_Reply(IBV_Buffer *buffer,IBV_Header header,IBV_Request *req);
static int Isend_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
static int Issend_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
static int IssendEager_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request);
static int SendEagerAck(uint16_t rankDst,uint32_t requestID);
static inline int RDMA_Write(uint16_t rankDst,uint32_t id,uint64_t remoteBuffer,uint32_t rkey,uint32_t limit,uint32_t remoteRequestID);
static int IBV_Init_RDMA_CM();
static int IBV_Init_TCP();
static int IBV_Finalize_RDMA_CM();
static int IBV_Finalize_TCP();
static int IBV_Barrier_TCP();
static int IBV_Barrier_IBV();
static int IBV_Context();
static int TCP_Connecting_Loop_v1(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data);
static int TCP_Connecting_Loop_v2(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data);
static int TCP_Connecting_Loop_v3(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data);


extern int max_recv_wr;

/*
 * Receive buffers of the pool of each peer, decided the first time that a pool is created: a fixed number if one was asked for, or what the memory
 * budget allows (ComputeRecvBuffers); never more than the receive queue of a QP can hold.
 */
static int RecvBuffersPerPeer(void)
{
	static int chosen = 0;

	if(chosen == 0)
	{
		uint32_t slot = rndv_threshold+HEADER_SIZE;
		int n = buffers_recv_num != IBVX_BUFFERS_RECV_AUTO ? buffers_recv_num : ComputeRecvBuffers((uint64_t)memory_budget_mb << 20,buffers_send_num,slot,nprocs-1,buffers_recv_min,buffers_recv_max);
		double mib;

		if(n > max_recv_wr)
		{
			fprintf(stderr,"Rank %u->%d receive buffers per peer do not fit in the receive queue of a QP (IBVX_MAX_RECV_WR is %d): using %d\n",rank,n,max_recv_wr,max_recv_wr);
			n = max_recv_wr;
		}

		mib = ((double)buffers_send_num + (double)n * (nprocs > 1 ? nprocs-1 : 0)) * slot / (1024.0 * 1024.0);

		if(buffers_recv_num == IBVX_BUFFERS_RECV_AUTO && mib > memory_budget_mb)
			fprintf(stderr,"Rank %u->The pools of buffers need %.1f MiB with the minimum of %d receive buffers per peer, more than IBVX_MEMORY_BUDGET (%d MiB)\n",rank,mib,n,memory_budget_mb);

		if(print_rdma_device_info == 1)
			fprintf(stderr,"Rank %u->Pools of buffers: %d for sending, %d per peer for receiving (%u bytes each), %.1f MiB registered\n",rank,buffers_send_num,n,slot,mib);

		chosen = n;
	}

	return chosen;
}

/*
 * The pool for sending and, if the device cannot send the control messages inline, the pool for them: without it a message of 20 bytes would take a
 * buffer of the size of the rendezvous threshold, and the answers of the protocol would wait for the buffers that data are using.
 */
static int CreateSendPools(void)
{
	if(CrearPoolBuffers(&poolEnvio,buffers_send_num,rndv_threshold+HEADER_SIZE,rank,POOL_SEND,pd)==-1)
		return -1;

	if(buffers_control_num > 0 && max_inline_data_value < IBVX_CONTROL_SLOT_SIZE)
	{
		if(CrearPoolBuffers(&poolControl,buffers_control_num,IBVX_CONTROL_SLOT_SIZE,rank,POOL_CONTROL,pd)==-1)
			return -1;

		controlPool=1;
	}

	if(print_rdma_device_info == 1)
		fprintf(stderr,"Rank %u->Inline data: %d bytes. Pool of control messages: %s\n",rank,max_inline_data_value > 0 ? max_inline_data_value : 0,controlPool ? "yes" : "no (the control messages are sent inline, or the pool is disabled)");

	return 0;
}

int IBV_RecvBuffersPerPeer()
{
	return RecvBuffersPerPeer();
}

int IBV_Init(int *argc, char **argv)
{
	int i;
	#ifdef DEBUG_CONN_LOOP
	double t1, t2, time;
	#endif

	if(*argc < 4)
	{
		fprintf(stderr,"IBV_Init(): rank nprocs machinesFile [APP_ARGS]\n");
        	exit(-1);
	}

	rank = atoi(argv[1]);
	nprocs = atoi(argv[2]);

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Init(): IBVX %u.%u started\n",rank,IBVX_VERNO_MAJOR,IBVX_VERNO_MINOR);
	#endif
	#ifdef DEBUG_CONN_LOOP
	t1 = dclock_sec();
	#endif

        if(readConfigurationFile(CONFIGURATION_FILE) == -1)
                return -1;

        #ifdef DEBUG
        printConfiguration();
        #endif

        /* 
         * Values specified in the configuration file may be overwritten
         * with environment variables at runtime 
         */
        checkEnvironment();

        if(readMachineFile(argv[3]) == -1)
                return -1;

	#ifdef DEBUG
	if(rank == 0)
	{
        	fprintf(stderr,"Rank %u->IBV_Init(): nprocs=%u, argc=%d\n",rank,nprocs,*argc);

		for(i=0;i<*argc;i++) 
                	fprintf(stderr,"Rank %u->IBV_Init(): argv[%d]=%s\n",rank,i,argv[i]);
       
	        for(i=0;i<nprocs;i++)
        	        fprintf(stderr,"Rank %u->IBV_Init(): process[%d]=%s,port[%d]=%d\n",rank,i,process[i],i,ports[i]);
	}
        #endif

	CreateIBVRequestList(&requestSendList);
        CreateIBVRequestList(&requestRecvList);
        CrearIBVBufferCache(&RDMACache);

        if((poolRecepcion=(PoolBuffers*)calloc(nprocs,sizeof(PoolBuffers))) == NULL)
        {
                perror("IBV_Init(): calloc");
                return -1;
        }

        /* Memory for Queue Pairs */
        if((qps=(struct ibv_qp**)calloc(nprocs,sizeof(struct ibv_qp*))) == NULL)
        {
                perror("IBV_Init(): calloc");
                return -1;
        }

        if((nsend_wr=calloc(nprocs,sizeof(int))) == NULL)
        {
                perror("IBV_Init(): calloc");
                return -1;
        }

	#ifdef DEBUG
	if(rank==0)
        	fprintf(stderr,"Rank %u->IBV_Init(): Using %s method\n",rank, ConvertNumber2InitMethod(ibvx_init));
        #endif

	// Configure some ibv values for QP creation
	SetMaxQP_WR(max_nsend_wr, max_nrecv_wr);

	switch(ibvx_init)
	{
		case IBVX_TCP_INIT_V1:
		case IBVX_TCP_INIT_V2:
		case IBVX_TCP_INIT_V3:
		{
			if(IBV_Init_TCP() == -1)
                                return -1;

			if(nprocs > 1)
                        {
				if(IBV_Barrier_TCP() == -1)
                                	return -1;
			}
		}break;
		case IBVX_RDMA_CM_INIT:
		{
			if(IBV_Init_RDMA_CM() == -1)
		                return -1;

			if(nprocs > 1)
			{
				if(IBV_Barrier_IBV() == -1)
					return -1;
			}
		}break;
		default:
		{
			fprintf(stderr,"Rank %u->IBV_Init(): This should never happen (errorcode %d)\n",rank, ibvx_init);
                        return -1;
		}
	}

	#ifdef DEBUG_CONN_LOOP
	t2 = dclock_sec();
        time = ( t2 > t1 ? t2 - t1 : 0.0 );
	fprintf(stderr,"Rank %u->IBV_Init(): total time %4.6f seconds\n",rank,time);
	#endif

	#ifdef DEBUG
        printConfiguration();
        #endif

	for(i=4;i<*argc;i++)
		argv[i-3] = argv[i];
	*argc = *argc - 3;

	if(print_rdma_device_info == 1 && printDeviceInfo(context,ib_port) == -1)
                return -1;

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Init(): ended\n",rank);
	#endif

	return 0;
}

int IBV_Finalize()
{
	int i;

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Finalize(): started\n",rank);
	#endif

	if(IBV_Barrier_IBV() == -1)
  	      return -1;

        for(i=0;i<nprocs;i++)
        {
                free(process[i]);

                if(i!=rank)
                {
                        if(LiberarPoolBuffers(&poolRecepcion[i])==-1)
                                return -1;

                        if(DestroyQP(qps[i])==-1)
                                return -1;
                }
        }

        if(controlPool && LiberarPoolBuffers(&poolControl)==-1)
                return -1;

        if(LiberarPoolBuffers(&poolEnvio)==-1)
                return -1;

        FreeIBVRequestList(&requestSendList);
        FreeIBVRequestList(&requestRecvList);

        freeCopyPool();

        if(BorrarIBVBufferCache(&RDMACache)==-1)
                return -1;

        if(DestroyCQ(cq)==-1)
                return -1;

        if(DestroyPD(pd)==-1)
                return -1;

	switch(ibvx_init)
        {
                case IBVX_TCP_INIT_V1:
		case IBVX_TCP_INIT_V2:
		case IBVX_TCP_INIT_V3:
                {
                        if(IBV_Finalize_TCP() == -1)
                                return -1;
                }break;
                case IBVX_RDMA_CM_INIT:
                {
			if(IBV_Finalize_RDMA_CM() == -1)
		                return -1;
                }break;
                default:
                {
                        fprintf(stderr,"Rank %u->IBV_Finalize(): This should never happen (errorcode %d)\n",rank, ibvx_init);
			return -1;
                }
	}

        free(nsend_wr);
        free(qps);
        free(poolRecepcion);
        free(process);
        free(ports);

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Finalize(): ended\n",rank);
	#endif

	return 0;
}

int IBV_Barrier()
{
	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Barrier(): started\n",rank);
	#endif

        if(IBV_Barrier_IBV() == -1)
                return -1;

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->IBV_Barrier(): ended\n",rank,time);
	#endif
	return 0;
}

static int IBV_Init_RDMA_CM()
{
	#ifdef DEBUG_CONN_LOOP
	double t1,t2,time;
	#endif
	int i,j,dest,ack=0;
	struct rdma_cm_event *event = NULL;
	int totalConnected=1;
	int route_error=0,rejected_error=0;
	int *resolved;
	uint64_t id;
	IBV_Buffer *buffer=NULL;
	IBV_RDMA_CM_Conn_Data *connectionDataAux = NULL;

	/* Creating RDMA event channel */
	if((event_channel = RDMA_CM_CreateChannel()) == NULL)
		return -1;

	/* Creating server RDMA socket */
	if(RDMA_CM_CreateSocket(event_channel, &socketListener) == -1)
		return -1;

	/* Listening on RDMA server socket */
	if(RDMA_CM_ListenOnSocket(socketListener, ports[rank], nprocs) == -1)
		return -1;

        if((resolved=(int *)calloc(nprocs,sizeof(int))) == NULL)
        {
                perror("IBV_Init_RDMA_CM(): calloc");
                return -1;
        }

	/* Creating client connection data */
	if((connectionData = (IBV_RDMA_CM_Conn_Data *)calloc(nprocs,sizeof(IBV_RDMA_CM_Conn_Data))) == NULL)
	{
		perror("IBV_Init_RDMA_CM(): calloc");
                return -1;
	}

	#ifdef DEBUG_CONN_LOOP
	fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Connecting Loop started\n",rank);
	t1 = dclock_sec();
	#endif

	/* Connecting Loop */
	while(totalConnected != nprocs)
	{
                for(i=0;i<rank;i++)
                {
			if(resolved[i] == 0)
			{
				#ifdef DEBUG4
		                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Resolving Address for process %s with rank %u in port %d\n",rank,process[i],i,ports[i]);
        		        #endif

                		/* Creating client RDMA socket */
	                	if(RDMA_CM_CreateSocket(event_channel, &(connectionData[i].socket)) == -1)
        	                	return -1;

	                	#ifdef DEBUG4
		                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): RDMA Socket created for process %u\n",rank, i);
        		        #endif

                		/* Starting resolving address for process with rank i */
		                if(RDMA_CM_ResolveAddress(connectionData[i].socket, process[i], ports[i]) == -1)
        		                return -1;

				resolved[i]=1;
			}
		}

		/* Block for events */
		if(RDMA_CM_GetEvent(event_channel, &event) == -1)
			return -1;

		ack = 0;

		#ifdef DEBUG4
		fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Received %s event\n",rank,RDMA_CM_GetEventString(event->event));
		#endif

		switch(event->event)                                                      
                {
                        case RDMA_CM_EVENT_CONNECT_REQUEST:                       
                        {
				memcpy(&dest, event->param.conn.private_data, sizeof(dest));

				#ifdef DEBUG4
				fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Connection request from rank %u\n",rank, dest);
				#endif

				connectionData[dest].socket = event->id;
				connectionData[dest].rank = dest;
				event->id->context = &(connectionData[dest]);

				if(context == NULL)
				{
					/* Get the context */
					context = event->id->verbs;

					/* Creating Protection Domain and Completion Queue */
    					if(IBV_Context() == -1)
                				return -1;

					if(CreateSendPools()==-1)
		        	                return -1;
                                }

				if((qps[dest] = RDMA_CM_CreateQP(event->id, pd, cq, cq)) == NULL)
	                        	return -1;

				#ifdef DEBUG4
				fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): QP created for process %u\n",rank, dest);
				#endif

				/* Create a pool of registered receive buffers for each node */
	                        if(CrearPoolBuffers(&poolRecepcion[dest],RecvBuffersPerPeer(),rndv_threshold+HEADER_SIZE,rank,POOL_RECV,pd)==-1)
        	                	return -1;
                	        
				/* Post the receive buffers to the QP */
	                        for(j=0;j<RecvBuffersPerPeer();j++)
        	                {
                	                if((buffer=ObtenerBufferLibre(&poolRecepcion[dest]))==NULL)
                        			return -1;

					IBVBUFFER_SET_ID(id, buffer->pos, dest)

	                        	if(Recv(qps[dest],buffer->addr,buffer->size,id,buffer->mr->lkey)==-1)
        	                                return -1;

                	                #ifdef DEBUG5
	                        	fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Put buffer buf_pos=%u with buf_id=%lu wr_id 0x%x in QP rank %u\n",rank,buffer->pos,buffer->id,id,dest);
        	                        #endif
				}

				if(RDMA_CM_Accept(connectionData[dest].socket) == -1)
					return -1;

                        }break; 
                        case RDMA_CM_EVENT_ESTABLISHED:                   
                        {
				connectionDataAux = (IBV_RDMA_CM_Conn_Data*)event->id->context;
				dest = connectionDataAux->rank;

				if(rank > dest)
				{
					 /* Create a pool of registered receive buffers for each node */
	                                if(CrearPoolBuffers(&poolRecepcion[dest],RecvBuffersPerPeer(),rndv_threshold+HEADER_SIZE,rank,POOL_RECV,pd)==-1)
        	                                return -1;

                	                /* Post the receive buffers to the QP */
        	                        for(j=0;j<RecvBuffersPerPeer();j++)
	                                {
                                        	if((buffer=ObtenerBufferLibre(&poolRecepcion[dest]))==NULL)
                                	                return -1;

						IBVBUFFER_SET_ID(id, buffer->pos, dest)

                        	                if(Recv(qps[dest],buffer->addr,buffer->size,id,buffer->mr->lkey)==-1)
                	                                return -1;

        	                                #ifdef DEBUG5
	                                        fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Put buffer buf_pos=%u with buf_id=%lu wr_id 0x%x in QP rank %u\n",rank,buffer->pos,buffer->id,id,dest);
                                        	#endif
                                	}
					if(rdma_device == IBVX_RDMA_IWARP_DEVICE)
					{
						if(IBV_Send(&rank,sizeof(int),dest,IBVX_TAG,IBVX_CONTEXT) == -1)
			                                return -1;
					}
				}
				else if(rdma_device == IBVX_RDMA_IWARP_DEVICE)
				{
					int aux;
					ibv_status_t status;

					if(IBV_Recv(&aux,sizeof(int),dest,IBVX_TAG,IBVX_CONTEXT,&status) == -1)
        	                 		return -1;
				}

				totalConnected++;

				#ifdef DEBUG4
				fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Connected with %u\n",rank,dest);
				#endif
                        }break;
                        case RDMA_CM_EVENT_ADDR_RESOLVED:
                        {
				if((dest=SearchRDMASocket(connectionData, event->id, rank)) == -1)
					return -1;

				#ifdef DEBUG4
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Resolved Address for process %u in port %d\n",rank, dest, ports[dest]);
				#endif

				connectionData[dest].socket = event->id;
                                connectionData[dest].rank = dest;
                                event->id->context = &(connectionData[dest]);

				if(context == NULL)
                                {	
                                        /* Get the context */
                                        context = event->id->verbs;

                                        /* Creating Protection Domain and Completion Queue */
                                        if(IBV_Context() == -1)
                                                return -1;

					if(CreateSendPools()==-1)
			                        return -1;
	                        }

				if((qps[dest] = RDMA_CM_CreateQP(connectionData[dest].socket, pd, cq, cq)) == NULL)
                                        return -1;

                                #ifdef DEBUG4
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): QP created for process %u\n",rank, dest);
                                #endif

				if(RDMA_CM_ResolveRoute(connectionData[dest].socket) == -1)
					return -1;
                        }break;                   
                        case RDMA_CM_EVENT_ROUTE_RESOLVED:
                        {
				connectionDataAux = (IBV_RDMA_CM_Conn_Data*)event->id->context;
                                dest = connectionDataAux->rank;

				#ifdef DEBUG4
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Resolved Route for process %u in port %d\n",rank, dest, ports[dest]);
				#endif

				if(RDMA_CM_Connect(connectionData[dest].socket, dest) == -1)
					return -1;
                        }break;
			case RDMA_CM_EVENT_ROUTE_ERROR:
                        {
                                connectionDataAux = (IBV_RDMA_CM_Conn_Data*)event->id->context;
                                dest = connectionDataAux->rank;
                                route_error++;

                                #ifdef DEBUG4
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Resolved Route Error for process %u in port %d\n",rank, dest, ports[dest]);
                                #endif

                                if(RDMA_CM_ResolveRoute(connectionData[dest].socket) == -1)
                                        return -1;

                        }break;
			case RDMA_CM_EVENT_ADDR_ERROR:
			{
				fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Received %s event: Are you using the RDMA_CM interfaces IP addresses?\n",rank,RDMA_CM_GetEventString(event->event));
                                return -1;
			}break;
			case RDMA_CM_EVENT_REJECTED:
			{
                                connectionDataAux = (IBV_RDMA_CM_Conn_Data*)event->id->context;
                                dest = connectionDataAux->rank;
				rejected_error++;

                                #ifdef DEBUG4
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Rejected connection from process %u in port %d (status %u)\n",rank, dest, ports[dest], event->status);
                                #endif

                                if(event->status != 8) //IB_CM_REJ_INVALID_SERVICE_ID
                                {
					fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): received RDMA_CM_EVENT_REJECTED (status %u)\n",rank,event->status);
					return -1;
				}

                                /* This means that the server process is not listening yet and we can retry */
                                resolved[dest]=0;

       	                        if(connectionData[dest].socket->qp)
               	                {
                       	                if(RDMA_CM_DestroyQP(connectionData[dest].socket) == -1)
                               	                return -1;
                               	}

                                #ifdef DEBUG4
       	                        fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): QP destroyed for process %u\n",rank, dest);
               	                #endif


                                if(RDMA_CM_AckEvent(event) == -1)
                                        return -1;

                                ack=1;

                       	        if(RDMA_CM_DestroySocket(connectionData[dest].socket) == -1)
                               	        return -1;

                                #ifdef DEBUG4
       	                        fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): RDMA Socket destroyed for process %u\n",rank, dest);
               	                #endif

				usleep(SLEEP_10MS);
			}break;
                        default:                                                         
                        {
                                fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Caught unhandled event %s (status %u)\n",rank,RDMA_CM_GetEventString(event->event),event->status);
                                return -1;
                        }
                }

                if(!ack)
                {
			if(RDMA_CM_AckEvent(event) == -1)
				return -1;
		}
	}	

	#ifdef DEBUG_CONN_LOOP
	t2 = dclock_sec();
	time = ( t2 > t1 ? t2 - t1 : 0.0 );
	fprintf(stderr,"Rank %u->IBV_Init_RDMA_CM(): Connecting Loop ended (%d route errors, %d rejected errors, %4.6f seconds)\n",rank,route_error,rejected_error,time);
	#endif

	#ifdef DEBUG4
	if(rank == 0 && nprocs > 1)
        	PrintQPAttributes(qps[1]);
	#endif

	if(nprocs > 1)
		ib_port_mtu = ConvertEnumMTU(atributosPort.active_mtu);

	free(resolved);

	return 0;
}

static int IBV_Init_TCP()
{
	#ifdef DEBUG_CONN_LOOP
	double t1,t2,time;
	#endif
	int i,j;
	uint64_t id;
	IBV_TCP_Conn_Data *conn_data = NULL;
	IBV_TCP_Conn_Data my_data;
	IBV_Buffer *buffer = NULL;

	/* Open the specified port of the RDMA device */
	if((context=OpenRDMADevice(rdma_device_name,ib_port)) == NULL)
		return -1;

	/* Protection Domain, Completion Queue */
	if(IBV_Context() == -1)
		return -1;

	/* Common data to send to all the nodes: RANK, LID, MTU, GID */
	my_data.rank = rank;
	my_data.lid = atributosPort.lid;
	my_data.gid_index = ib_port_gid_index;

	if(GetGIDValue(context,ib_port,ib_port_gid_index,&my_data.gid) == -1)
		return -1;

	int active_mtu = ConvertEnumMTU(atributosPort.active_mtu);
	if(active_mtu == -1)
		return -1;

	if(ib_port_mtu > active_mtu)
	{
		#ifdef DEBUG4
                fprintf(stderr,"Rank %u->IBV_Init_TCP(): Invalid IBVX_PORT_MTU specified: %d (is bigger than active mtu in the RDMA device port used). It was changed to active value: %d\n",rank,ib_port_mtu,active_mtu);
                #endif
                ib_port_mtu = active_mtu;
	}

	my_data.mtu = ConvertMTUEnum(ib_port_mtu);
	if(my_data.mtu == -1)
		return -1;
	
	#ifdef DEBUG4
	if(rank==0)
		fprintf(stderr,"Rank %u->IBV_Init_TCP: Using MTU: %d (%d)\n",rank,ib_port_mtu,my_data.mtu);
	#endif

	if((conn_data=(IBV_TCP_Conn_Data*)calloc(nprocs,sizeof(IBV_TCP_Conn_Data))) == NULL)
        {
                perror("IBV_Init_TCP(): calloc");
                return -1;
        }

	#ifdef DEBUG_CONN_LOOP
	fprintf(stderr,"Rank %u->IBV_Init_TCP(): Connecting Loop started\n",rank);
	t1 = dclock_sec();
	#endif

	if(nprocs > 1)
	{
		switch(ibvx_init)
		{
			case IBVX_TCP_INIT_V1:
			{
				if(TCP_Connecting_Loop_v1(conn_data,my_data) == -1)
					return -1;
			}break;
			case IBVX_TCP_INIT_V2:
	                {
                	        if(TCP_Connecting_Loop_v2(conn_data,my_data) == -1)
        	                        return -1;
	                }break;
			case IBVX_TCP_INIT_V3:
        	        {
	                        if(TCP_Connecting_Loop_v3(conn_data,my_data) == -1)
                	                return -1;
        	        }break;
			default:
			{
				fprintf(stderr,"Rank %u->IBV_Init_TCP(): This should never happen (errorcode %d)\n",rank, ibvx_init);
                	        return -1;
			}
		}
	}

	/* Create the pool of registered send buffers */
	if(CreateSendPools()==-1)
		return -1;

	/* Connect the QPs to each other, moving them to the RTS state */
	for(i=0;i<nprocs;i++)
	{
		if(i!=rank)
		{	
			/* Create a pool of registered receive buffers for each node */
			if(CrearPoolBuffers(&poolRecepcion[i],RecvBuffersPerPeer(),rndv_threshold+HEADER_SIZE,rank,POOL_RECV,pd)==-1)
				return -1;

			/* Post the receive buffers to each QP */
			for(j=0;j<RecvBuffersPerPeer();j++)
			{
				if((buffer=ObtenerBufferLibre(&poolRecepcion[i]))==NULL)
					return -1;

				IBVBUFFER_SET_ID(id, buffer->pos, i)

				if(Recv(qps[i],buffer->addr,buffer->size,id,buffer->mr->lkey)==-1)
					return -1;

				#ifdef DEBUG5
				fprintf(stderr,"Rank %u->IBV_Init_TCP(): Put buffer buf_pos=%u with buf_id=%lu wr_id 0x%x in QP rank %u\n",rank,buffer->pos,buffer->id,id,i);
				#endif
			}

			if(QP_Init2Rtr(context,qps[i],ib_port,conn_data[i].qp_num,conn_data[i].lid,conn_data[i].mtu,conn_data[i].gid,ib_port_gid_index)==-1)
				return -1;

			if(QP_Rtr2Rts(context,qps[i])==-1)
				return -1;
		}
	}

	#ifdef DEBUG_CONN_LOOP
	t2 = dclock_sec();
	time = ( t2 > t1 ? t2 - t1 : 0.0 );
	fprintf(stderr,"Rank %u->IBV_Init_TCP(): Connecting Loop ended (%4.6f seconds)\n",rank,time);
	#endif

	#ifdef DEBUG4
        if(rank == 0 && nprocs > 1)
        	PrintQPAttributes(qps[1]);
        #endif

	free(conn_data);

	return 0;
}

static int IBV_Finalize_RDMA_CM()
{
	int i;

	/* Destroy server socket */
	if(RDMA_CM_DestroySocket(socketListener) == -1)
		return -1;

	#ifdef DEBUG4
	fprintf(stderr,"Rank %u->IBV_Finalize_RDMA_CM(): server socket destroyed\n",rank);
	#endif

	/* Destroy client sockets */
	for(i=0;i<rank;i++)
	{
		if(RDMA_CM_DestroySocket(connectionData[i].socket) == -1)
			return -1;
	}

	#ifdef DEBUG4
	fprintf(stderr,"Rank %u->IBV_Finalize_RDMA_CM(): client sockets destroyed\n",rank);
	#endif

        /* Destroy RDMA event channel */
        RDMA_CM_DestroyChannel(event_channel);

	#ifdef DEBUG4
	fprintf(stderr,"Rank %u->IBV_Finalize_RDMA_CM(): event channel destroyed\n",rank);
	#endif

	free(connectionData);

	return 0;
}

static int IBV_Finalize_TCP()
{
	if(CloseRDMADevice(context)==-1)
		return -1;

	return 0;
}

static int IBV_Barrier_IBV()
{
	int i, root = 0;
	char message = 'r';
	ibv_status_t status;

	if(rank == root)
	{
		for(i=1;i<nprocs;i++)
		{
			if(IBV_Recv(&message,sizeof(char),IBVX_ANY_RANK,IBVX_TAG,IBVX_CONTEXT,&status) == -1)
				return -1;

			#ifdef DEBUG2
			fprintf(stderr,"IBV_Barrier_IBV: Rank %u->Received from %u\n",rank,status.rankSrc);
			#endif
		}
		for(i=1;i<nprocs;i++)
		{
			if(IBV_Send(&message,sizeof(char),i,IBVX_TAG,IBVX_CONTEXT) == -1)
				return -1;

			#ifdef DEBUG2
			fprintf(stderr,"IBV_Barrier_IBV: Rank %u->Sent to %u\n",rank,i);
			#endif
		}
	}
	else
	{
		if(IBV_Send(&message,sizeof(char),root,IBVX_TAG,IBVX_CONTEXT) == -1)
			return -1;

		#ifdef DEBUG2
		fprintf(stderr,"IBV_Barrier_IBV: Rank %u->Sent to %u\n",rank,root);
		#endif

		if(IBV_Recv(&message,sizeof(char),root,IBVX_TAG,IBVX_CONTEXT,&status) == -1)
			return -1;

		#ifdef DEBUG2
		fprintf(stderr,"IBV_Barrier_IBV: Rank %u->Received from %u\n",rank,status.rankSrc);
		#endif
	}
	return 0;
}

static int IBV_Barrier_TCP()
{
	int i;
	int sl;
	int ss;
	int temp[nprocs];
	int ping=rank;
	socklen_t address_size=sizeof(struct sockaddr_storage);
	struct sockaddr_storage their_addr;

	if(rank == 0)
	{
		/* Listening socket */
		if((sl=createSocketTCP(NULL,ports[rank],1)) == -1)
        	        return -1;

		/* Receive from the other processes */
		for(i=1;i<nprocs;i++)
		{
			if((temp[i]=accept(sl,(struct sockaddr *)&their_addr,&address_size)) == -1)
			{   
				perror("IBV_Barrier_TCP(): accept");    
				return -1;  
			}
  
			/* Recibimos ping */  
			if (recv(temp[i],&ping,sizeof(int),MSG_WAITALL)==-1)   
			{   
				perror("IBV_Barrier_TCP(): recv master");    
				return -1;  
			}
			#ifdef DEBUG2
			fprintf(stderr,"IBV_Barrier_TCP(): Rank %u receives from rank %u\n",rank,ping);
			#endif
		}

		ping=0;
		for(i=1;i<nprocs;i++)
		{	
			/* Send ping to process i */  
			if (send(temp[i],&ping,sizeof(int),0) == -1)   
			{		   
				perror("IBV_Barrier_TCP(): send master");    
				return -1;  
			}
			close(temp[i]);
			#ifdef DEBUG2
			fprintf(stderr,"IBV_Barrier_TCP(): Rank %u sends to rank %u\n",rank,i);
			#endif
		}
		close(sl);
	}	
	else
	{
		if((ss=createSocketTCP(process[0],ports[0],0)) == -1)
                        return -1;

		/* Send ping to process 0 */
		if (send(ss,&ping,sizeof(int),0) == -1)   
		{  
			perror ("IBV_Barrier_TCP(): send slave");  
			return -1; 
		}
		#ifdef DEBUG2
  		fprintf(stderr,"IBV_Barrier_TCP(): Rank %u sends to rank 0\n",rank);
		#endif
			
		/* Receive ping from process 0 */ 
		if (recv(ss,&ping,sizeof(int),MSG_WAITALL) == -1)
		{
			perror ("IBV_Barrier_TCP(): recv slave");  
			return -1;  
		}
		#ifdef DEBUG2
		fprintf(stderr,"IBV_Barrier_TCP(): Rank %u receives from rank %u\n",rank,ping);
		#endif

		close(ss);
	}

	return 0;
}

uint16_t IBV_Rank()
{
	return rank;
}

uint16_t IBV_Size()
{
	return nprocs;
}

/*
* Copy buffers: registered memory that a caller can use as the data of a non-blocking operation when its own memory cannot stay where it is until
* the operation completes (the array of a Java program, which the garbage collector may move). They are registered once and reused, and never
* come from malloc/free: the cache of registered buffers goes by address, so memory that is freed and allocated again at the same address
* would keep a stale registration. Idle buffers are kept up to COPY_POOL_IDLE_MAX bytes; beyond that a buffer is released when it is put back.
*/
#define COPY_POOL_MIN_CLASS	4096u
#define COPY_POOL_POW2_MAX	(1u<<20)
#define COPY_POOL_IDLE_MAX	((uint64_t)64<<20)

typedef struct tCopyBuffer
{
	void *addr;
	uint32_t size;
	struct ibv_mr *mr;
	uint8_t inuse;
	struct tCopyBuffer *next;
} CopyBuffer;

static CopyBuffer *copyPool = NULL;
static uint64_t copyPoolIdle = 0;	/* Bytes of the buffers that are not in use */

/* Powers of two up to 1 MiB and multiples of 1 MiB above it: the waste stays below a half */
static uint32_t copyBufferClass(uint32_t size)
{
	uint32_t cls = COPY_POOL_MIN_CLASS;

	if(size > COPY_POOL_POW2_MAX)
		return (uint32_t)((((uint64_t)size + COPY_POOL_POW2_MAX - 1) / COPY_POOL_POW2_MAX) * COPY_POOL_POW2_MAX);

	while(cls < size)
		cls <<= 1;

	return cls;
}

static void releaseCopyBuffer(CopyBuffer *buf)
{
	if(ibvx_rcache == 1)
		RemoveIBVBufferCache(&RDMACache,buf->addr);

	DeregisterMR(buf->mr);
	free(buf->addr);
	free(buf);
}

void* IBV_GetCopyBuffer(uint32_t size)
{
	uint32_t cls = copyBufferClass(size);
	CopyBuffer *buf;

	for(buf = copyPool; buf != NULL; buf = buf->next)
	{
		if(!buf->inuse && buf->size == cls)
		{
			buf->inuse = 1;
			copyPoolIdle -= buf->size;
			return buf->addr;
		}
	}

	if((buf = (CopyBuffer*)malloc(sizeof(CopyBuffer))) == NULL)
		return NULL;

	if(posix_memalign(&buf->addr,COPY_POOL_MIN_CLASS,cls) != 0)
	{
		free(buf);
		return NULL;
	}

	if((buf->mr = RegisterMR(pd,buf->addr,cls)) == NULL)
	{
		free(buf->addr);
		free(buf);
		return NULL;
	}

	if(ibvx_rcache == 1 && InsertarIBVBufferCache(&RDMACache,buf->addr,cls,buf->mr) == NULL)
	{
		DeregisterMR(buf->mr);
		free(buf->addr);
		free(buf);
		return NULL;
	}

	buf->size = cls;
	buf->inuse = 1;
	buf->next = copyPool;
	copyPool = buf;

	return buf->addr;
}

void IBV_PutCopyBuffer(void *addr)
{
	CopyBuffer *buf, *prev = NULL;

	for(buf = copyPool; buf != NULL; prev = buf, buf = buf->next)
	{
		if(buf->addr == addr)
		{
			buf->inuse = 0;
			copyPoolIdle += buf->size;

			if(copyPoolIdle > COPY_POOL_IDLE_MAX)
			{
				if(prev == NULL)
					copyPool = buf->next;
				else
					prev->next = buf->next;

				copyPoolIdle -= buf->size;
				releaseCopyBuffer(buf);
			}
			return;
		}
	}
}

static void freeCopyPool(void)
{
	while(copyPool != NULL)
	{
		CopyBuffer *buf = copyPool;

		copyPool = buf->next;
		releaseCopyBuffer(buf);
	}

	copyPoolIdle = 0;
}

int IBV_IsendCopies(uint32_t size,uint16_t rankDst)
{
	/* Eager to another process: IBV_Isend copies the data to a registered buffer before it returns (see IBV_Isend) */
	return rankDst != rank && size <= (uint32_t)rndv_threshold;
}

/* The message of a synchronous eager send also carries the id of the request (EAGER_SYNC_FIELD_SIZE) */
static int IssendIsEager(uint32_t size,uint32_t extra,uint16_t rankDst)
{
	return rankDst != rank && (uint64_t)size + extra + EAGER_SYNC_FIELD_SIZE <= (uint64_t)rndv_threshold;
}

int IBV_IssendCopies(uint32_t size,uint16_t rankDst)
{
	return IssendIsEager(size,0,rankDst);
}

/* objects is the number of objects of a message of serialized objects, -1 for any other message */
static int Isend_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	ibv_request_t req;
	IBV_Buffer *buf = NULL;
	uint64_t id;
	uint32_t extra = objects >= 0 ? OBJECTS_FIELD_SIZE : 0;

	if(size + extra > rndv_threshold)	/* RENDEZVOUS -> RDMA */
	{
		if(Issend_(buffer,size,objects,rankDst,tag,context,request) == -1)
			return -1;

		return 0;
	}
	
	if ((req = InsertIBVRequest(&requestSendList)) == NULL)
	        return -1;

	/* EAGER -> SEND */
	*request = req;
	req->bytes=size;
	req->peer_rank=rankDst;
	req->header[0]=rank;
	req->header[1]=tag;
	req->header[2]=context;
	req->header[3]=objects >= 0 ? (EAGER | IBVX_OBJECTS_FLAG) : EAGER;
	req->objects=objects;
	req->type=REQUEST_SEND;

	/* Local Communication */
	if(rankDst == rank)
	{
		req->completed=0;
		req->buffer=buffer;
		req->header[0]=IBVX_SELF_SEND;

		if(manageLocalComunication(req) == -1)
			return -1;

		return 0;
	}

	uint32_t totalSize = size+extra+HEADER_SIZE;
	int inline_flag;

	if ((buf = GetSendBuffer(totalSize, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id, buf, rankDst)

	if(GetSendWR(rankDst) == -1)
		return -1;

	if(memcmp(req->header,buf->addr,HEADER_SIZE) != 0)
        	memcpy(buf->addr,req->header,HEADER_SIZE);

	if(objects >= 0)
	{
		uint32_t count = objects;

		memcpy((buf->addr)+HEADER_SIZE,&count,sizeof(count));
	}

	memcpy((buf->addr)+HEADER_SIZE+extra,buffer,size);

	if(Send(qps[rankDst],buf->addr,totalSize,id,buf->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;

	req->completed=1;

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->Isend to Rank %u, with tag %u context %u size %u bytes type %u, using QPN=0x%x\n",rank,rankDst,req->header[1],req->header[2],req->bytes,req->header[3],qps[rankDst]->qp_num);
	#endif
	return 0;
}

static int Issend_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	ibv_request_t req;
	IBV_Buffer *bufSend = NULL;
	uint64_t id;

	if(IssendIsEager(size,objects >= 0 ? OBJECTS_FIELD_SIZE : 0,rankDst))
		return IssendEager_(buffer,size,objects,rankDst,tag,context,request);

	if ((req = InsertIBVRequest(&requestSendList)) == NULL)
	        return -1;

	*request = req;
	req->completed=0;
	req->bytes=size;
	req->peer_rank=rankDst;
	req->header[0]=rank;
	req->header[1]=tag;
	req->header[2]=context;
	req->header[3]=objects >= 0 ? (RNDZV_START | IBVX_OBJECTS_FLAG) : RNDZV_START;
	req->objects=objects;
	req->type=REQUEST_SEND_RDMA_WRITE;
	
	/* Local Communication */
	if(rankDst == rank)
	{
		req->type=REQUEST_SEND;
		req->buffer=buffer;
		req->header[0]=IBVX_SELF_SEND;

		if(manageLocalComunication(req) == -1)
			return -1;

                return 0;
	}

	req->ibv_buf.addr=buffer;
	req->ibv_buf.size=size;
	req->ibv_buf.mr=NULL;

	/* RNDZV START */
	uint32_t totalSize = RNDZV_START_MSG_SIZE + (objects >= 0 ? OBJECTS_FIELD_SIZE : 0);
	int inline_flag;

	if ((bufSend = GetSendBuffer(totalSize, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id, bufSend, rankDst)

       if(GetSendWR(rankDst) == -1)
	       return -1;

	if(memcmp(req->header,bufSend->addr,HEADER_SIZE) != 0)
        	memcpy(bufSend->addr,req->header,HEADER_SIZE);

	*((uint32_t*)((bufSend->addr)+HEADER_SIZE)) = req->id;
	*((uint32_t*)((bufSend->addr)+HEADER_SIZE+sizeof(req->id))) = size;

	if(objects >= 0)
		*((uint32_t*)((bufSend->addr)+HEADER_SIZE+sizeof(req->id)+sizeof(uint32_t))) = objects;

	if(Send(qps[rankDst],bufSend->addr,totalSize,id,bufSend->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;
	/* END RNDZV START */

	#ifdef DEBUG3
        fprintf(stderr,"Rank %u->RNDZV_START id %u to Rank %u tag %u context %u size %u bytes\n",rank,req->id,rankDst,tag,context,size);
        #endif

	if(ibvx_rcache == 1)
	{
		/* Check whether the buffer is registered */
		if((req->ibv_buf.mr=IBVBufferRegistrado(&RDMACache,buffer,size)) == NULL)
		{
			/* Register the send buffer */
			if((req->ibv_buf.mr=RegisterMR(pd,buffer,size)) == NULL)
				return -1;

			/* Put the registered buffer in the cache */
			if(InsertarIBVBufferCache(&RDMACache,buffer,size,req->ibv_buf.mr)==NULL)
				return -1;

			#ifdef DEBUG6
			fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes NOT registered, it was registered with: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,buffer,size,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
			#endif
		}
		#ifdef DEBUG6
		else
			fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes already registered: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,buffer,size,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
		#endif
	}
	else
	{
		/* Register the send buffer */
		if((req->ibv_buf.mr=RegisterMR(pd,buffer,size)) == NULL)
			return -1;

		#ifdef DEBUG6
                fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes NOT registered, it was registered with: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,buffer,size,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
                #endif
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->Issend to Rank %u, message with tag %u context %u size %u bytes type %u, using QPN=0x%x\n",rank,rankDst,req->header[1],req->header[2],req->bytes,req->header[3],qps[rankDst]->qp_num);
	#endif

	return 0;
}

/*
 * A synchronous send of a small message goes eager, as a standard one, and the receiver acknowledges it when a receive matches it (SendEagerAck),
 * which is what completes the request: no memory of the program is registered or read after this call has returned. Only to another process.
 */
static int IssendEager_(void *buffer,uint32_t size,int32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	ibv_request_t req;
	IBV_Buffer *buf = NULL;
	uint64_t id;
	uint32_t extra = EAGER_SYNC_FIELD_SIZE + (objects >= 0 ? OBJECTS_FIELD_SIZE : 0);
	uint32_t totalSize = HEADER_SIZE + extra + size;
	char *data;
	int inline_flag;

	if ((req = InsertIBVRequest(&requestSendList)) == NULL)
		return -1;

	*request = req;
	req->completed=0;
	req->bytes=size;
	req->peer_rank=rankDst;
	req->header[0]=rank;
	req->header[1]=tag;
	req->header[2]=context;
	req->header[3]=objects >= 0 ? (EAGER_SYNC | IBVX_OBJECTS_FLAG) : EAGER_SYNC;
	req->objects=objects;
	req->type=REQUEST_SEND_SYNC;
	req->protocol=EAGER_PROTOCOL;

	if ((buf = GetSendBuffer(totalSize, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id, buf, rankDst)

	if(GetSendWR(rankDst) == -1)
		return -1;

	data = (char*)buf->addr;
	memcpy(data,req->header,HEADER_SIZE);
	memcpy(data+HEADER_SIZE,&req->id,sizeof(req->id));

	if(objects >= 0)
	{
		uint32_t count = objects;

		memcpy(data+HEADER_SIZE+EAGER_SYNC_FIELD_SIZE,&count,sizeof(count));
	}

	memcpy(data+HEADER_SIZE+extra,buffer,size);

	if(Send(qps[rankDst],buf->addr,totalSize,id,buf->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->Issend (eager) to Rank %u, with tag %u context %u size %u bytes type %u, request %u\n",rank,rankDst,tag,context,size,req->header[3],req->id);
	#endif
	return 0;
}

/* The receive that matched an EAGER_SYNC message tells the sender, so that its request completes */
static int SendEagerAck(uint16_t rankDst,uint32_t requestID)
{
	IBV_Buffer *buf = NULL;
	IBV_Header header;
	uint64_t id;
	int inline_flag;

	if ((buf = GetSendBuffer(EAGER_ACK_MSG_SIZE, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id, buf, rankDst)

	if(GetSendWR(rankDst) == -1)
		return -1;

	header[0]=rank;
	header[1]=0;
	header[2]=0;
	header[3]=EAGER_ACK;
	memcpy(buf->addr,header,HEADER_SIZE);
	memcpy((char*)buf->addr+HEADER_SIZE,&requestID,sizeof(requestID));

	if(Send(qps[rankDst],buf->addr,EAGER_ACK_MSG_SIZE,id,buf->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;

	return 0;
}

int IBV_Isend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	return Isend_(buffer,size,-1,rankDst,tag,context,request);
}

int IBV_Issend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	return Issend_(buffer,size,-1,rankDst,tag,context,request);
}

int IBV_IsendObjects(void *buffer,uint32_t size,uint32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	return Isend_(buffer,size,(int32_t)objects,rankDst,tag,context,request);
}

int IBV_IssendObjects(void *buffer,uint32_t size,uint32_t objects,uint16_t rankDst,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	return Issend_(buffer,size,(int32_t)objects,rankDst,tag,context,request);
}
	
static int Irecv_(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_sink_t sink,void *sink_arg,ibv_request_t *request)
{
	ibv_request_t req;

	if ((req = InsertIBVRequest(&requestRecvList)) == NULL)
	        return -1;

	*request = req;
	req->type=REQUEST_RECV;
	req->bytes=size;
	req->msg_bytes=0;
	req->objects=-1;
	req->peer_rank=rankSrc;
	req->completed=0;
	req->buffer=buffer;
	req->sink=sink;
	req->sink_arg=sink_arg;
	req->owns_buffer=0;
	req->header[0]=rankSrc;
	req->header[1]=tag;
	req->header[2]=context;

	if(size > rndv_threshold)
	{
		req->header[3]=RNDZV_START;
		req->protocol=RENDEZVOUS_PROTOCOL;
	}
	else
	{
		req->header[3]=EAGER;
		req->protocol=EAGER_PROTOCOL;
	}

	/* Local Communication */
	if(rankSrc == rank || rankSrc == IBVX_ANY_RANK)
	{
		if(manageLocalComunication(req) == -1)
			return -1;
	
		if(req->completed || rankSrc == rank)
			return 0;
	}

	if(IBV_Test(request,NULL) == -1)
		return -1;
	
	#ifdef DEBUG3
	if(rankSrc != IBVX_ANY_RANK && rankSrc != rank)
		fprintf(stderr,"Rank %u->Irecv from Rank %u, message with tag %u context %u size %u bytes type %u, using QPN=0x%x\n",rank,rankSrc,req->header[1],req->header[2],req->bytes,req->header[3],qps[rankSrc]->qp_num);
	else
		fprintf(stderr,"Rank %u->Irecv from Rank %u, message with tag %u context %u size %u bytes type %u\n",rank,rankSrc,req->header[1],req->header[2],req->bytes,req->header[3]);
	#endif

	return 0;
}

int IBV_Irecv(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_request_t *request)
{
	return Irecv_(buffer,size,rankSrc,tag,context,NULL,NULL,request);
}

int IBV_IrecvSink(uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_sink_t sink,void *arg,ibv_request_t *request)
{
	return Irecv_(NULL,size,rankSrc,tag,context,sink,arg,request);
}

/*
 * The message that arrived first among those that a receive or a probe matches: from the given source, or from any of them (the first of every
 * source, the one that arrived first of all, so that a source with a low rank cannot keep the others waiting). Its source is in the header of the
 * message.
 */
static IBV_Buffer* FindMessage(uint16_t rankSrc,IBV_Header header)
{
	IBV_Buffer *found=NULL;
	int first=rankSrc;
	int n=rankSrc+1;
	int i;

	if(rankSrc == IBVX_ANY_RANK)
	{
		first=0;
		n=nprocs;
	}

	for(i=first;i<n;i++)
	{
		IBV_Buffer *buf;

		if(i==rank)
			continue;

		if((buf=BuscarBufferRecvCompleted(&poolRecepcion[i],header)) != NULL && (found == NULL || buf->arrival < found->arrival))
			found=buf;
	}

	return found;
}

/*
 * The eager message in buf, which matches the receive req (header[0] and header[1] are already those of the message), is delivered: its data go to the
 * sink or the buffer of the receive, and the receive is completed. The source is the one in the message, the receive may be from any.
 */
static int CompleteEager(IBV_Request *req,IBV_Buffer *buf,uint16_t msgType)
{
	int sync=(msgType & IBVX_TYPE_MASK) == EAGER_SYNC;
	int objectsMsg=(msgType & IBVX_OBJECTS_FLAG) != 0;
	uint32_t lead=HEADER_SIZE+(sync ? EAGER_SYNC_FIELD_SIZE : 0);
	uint32_t skip=objectsMsg ? OBJECTS_FIELD_SIZE : 0;
	uint32_t sent=buf->bytes-lead-skip;
	uint32_t ackId=sync ? *((uint32_t*)((buf->addr)+HEADER_SIZE)) : 0;

	if(objectsMsg)
		req->objects=*((uint32_t*)((buf->addr)+lead));

	req->completed=1;
	req->msg_bytes=sent;

	/* req->bytes is still the room of the receive: a longer message is cut, never written past the buffer of the user */
	if(sent < req->bytes)
		req->bytes=sent;

	if(req->sink != NULL)
		req->sink(req->sink_arg,(buf->addr)+lead+skip,req->bytes);
	else
		memcpy(req->buffer,(buf->addr)+lead+skip,req->bytes);

	/* The message is matched, truncated or not: the synchronous sender may complete */
	if(sync && SendEagerAck(req->header[0],ackId) == -1)
		return -1;

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->RECV EAGER found!, buf_id=%lu bytes %u rankSrc %u rankDst %u tag %u context %u type %u\n",rank,buf->id,buf->bytes-HEADER_SIZE,req->header[0],rank,req->header[1],req->header[2],msgType & IBVX_TYPE_MASK);
	#endif

	return 0;
}

/*
 * The pool of a source is running out of buffers for new messages, because the receiver has not asked for the ones that arrived (it waits for a
 * message that is behind them, or it is busy): the messages that nobody has taken are copied to memory of their own, in the same place of the order
 * of the source, and their buffers go back to the queue pair, so that the sender is not stopped (it would retry for ever). Only when the buffers that
 * wait for messages are less than a quarter, and until they are half of them: a receiver that takes its messages never pays for the copy.
 */
static int DrainUnexpected(uint16_t rankSrc)
{
	PoolBuffers *pool = &poolRecepcion[rankSrc];
	uint32_t low = pool->tamano / 4 < 2 ? 2 : pool->tamano / 4;
	IBV_Buffer *buf = pool->primero;

	if(pool->numPosted >= low)
		return 0;

	while(buf != NULL && pool->numPosted < pool->tamano / 2)
	{
		IBV_Buffer *next = buf->next;

		if(buf->pos != UINT32_MAX)
		{
			IBV_Buffer *copy = (IBV_Buffer*)malloc(sizeof(IBV_Buffer));
			IBV_Buffer *aux;
			uint64_t id;

			if(copy == NULL || (copy->addr=malloc(buf->bytes)) == NULL)
			{
				perror("DrainUnexpected(): malloc");
				return -1;
			}

			memcpy(copy->addr,buf->addr,buf->bytes);
			copy->id=buf->id;
			copy->status=COMPLETED;
			copy->size=buf->bytes;
			copy->pos=UINT32_MAX;
			copy->bytes=buf->bytes;
			copy->control=0;
			copy->arrival=buf->arrival;
			copy->mr=NULL;
			copy->prev=buf->prev;
			copy->next=buf->next;

			if(buf->prev != NULL)
				buf->prev->next=copy;
			else
				pool->primero=copy;

			if(buf->next != NULL)
				buf->next->prev=copy;
			else
				pool->ultimo=copy;

			/* It is not in the list any more: DevolverBuffer must not take it out again */
			buf->prev=NULL;
			buf->next=NULL;
			buf->status=POSTED;

			if(DevolverBuffer(pool,buf->pos) == -1)
				return -1;

			if((aux=ObtenerBufferLibre(pool)) != NULL)
			{
				IBVBUFFER_SET_ID(id, aux->pos, rankSrc)

				if(Recv(qps[rankSrc],aux->addr,aux->size,id,aux->mr->lkey)==-1)
					return -1;
			}
		}

		buf=next;
	}

	return 0;
}

/* The message of buf has been consumed: its buffer is free, and goes back to the queue pair of its source so that the sender can use it again */
static int RepostRecvBuffer(uint16_t rankSrc,IBV_Buffer *buf)
{
	IBV_Buffer *aux;
	uint64_t id;

	/* A message that was copied out of the pool (DrainUnexpected): its buffer of the pool is already free and posted */
	if(buf->pos == UINT32_MAX)
	{
		PoolBuffers *pool = &poolRecepcion[rankSrc];

		if(buf->prev != NULL)
			buf->prev->next = buf->next;
		else
			pool->primero = buf->next;

		if(buf->next != NULL)
			buf->next->prev = buf->prev;
		else
			pool->ultimo = buf->prev;

		free(buf->addr);
		free(buf);
		return 0;
	}

	if(DevolverBuffer(&poolRecepcion[rankSrc],buf->pos) == -1)
		return -1;

	if((aux=ObtenerBufferLibre(&poolRecepcion[rankSrc]))!=NULL)
	{
		IBVBUFFER_SET_ID(id, aux->pos, rankSrc)

		if(Recv(qps[rankSrc],aux->addr,aux->size,id,aux->mr->lkey)==-1)
			return -1;

		#ifdef DEBUG5
		fprintf(stderr,"Rank %u->Put buffer buf_pos=%u with buf_id=%lu wr_id 0x%lx in QP rank %u\n",rank,aux->pos,aux->id,id,rankSrc);
		#endif
	}

	return 0;
}

/* A send to this process that nobody has received yet, which a receive from any source must take before the messages of the network (see manageLocalComunication) */
static int LocalSendWaiting(uint16_t tag,uint16_t context)
{
	IBV_Request *actual;

	for(actual = requestSendList.first; actual != NULL; actual = actual->next)
		if(!actual->completed && actual->header[0] == IBVX_SELF_SEND && (tag == IBVX_ANY_TAG || actual->header[1] == tag) && actual->header[2] == context)
			return 1;

	return 0;
}

int IBV_TryRecvEager(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_sink_t sink,void *sink_arg,ibv_status_t *status)
{
	IBV_Request req;
	IBV_Buffer *buf;
	uint16_t msgType;
	uint32_t lead;

	if(rankSrc == rank || (rankSrc != IBVX_ANY_RANK && rankSrc >= nprocs))
		return 0;

	if(rankSrc == IBVX_ANY_RANK && LocalSendWaiting(tag,context))
		return 0;

	if(checkCQ(POLL_CQ_RATE) == -1)
		return -1;

	req.header[1]=tag;
	req.header[2]=context;

	/* The oldest message that matches is the one to take: if it is not an eager one that fits, the ordinary receive deals with it */
	if((buf=FindMessage(rankSrc,req.header)) == NULL)
		return 0;

	msgType=*((uint16_t*)(buf->addr+(3*HEADER_FIELD_SIZE)));

	if((msgType & IBVX_TYPE_MASK) != EAGER && (msgType & IBVX_TYPE_MASK) != EAGER_SYNC)
		return 0;

	lead=HEADER_SIZE+((msgType & IBVX_TYPE_MASK) == EAGER_SYNC ? EAGER_SYNC_FIELD_SIZE : 0)+((msgType & IBVX_OBJECTS_FLAG) ? OBJECTS_FIELD_SIZE : 0);

	if(buf->bytes-lead > size)
		return 0;

	req.header[0]=*((uint16_t*)(buf->addr));
	req.header[1]=*((uint16_t*)(buf->addr+(HEADER_FIELD_SIZE)));
	req.buffer=buffer;
	req.bytes=size;
	req.objects=-1;
	req.sink=sink;
	req.sink_arg=sink_arg;
	req.completed=0;

	if(CompleteEager(&req,buf,msgType) == -1 || RepostRecvBuffer(req.header[0],buf) == -1)
		return -1;

	if(status != NULL)
	{
		status->rankSrc=req.header[0];
		status->tag=req.header[1];
		status->bytes=req.bytes;
		status->msg_bytes=req.msg_bytes;
		status->objects=req.objects >= 0 ? req.objects : 0;
	}

	return 1;
}

int IBV_Wait(ibv_request_t *request,ibv_status_t *status)
{	
	int completed=0;
	ibv_request_t req = *request;

	do
	{
		if((completed=IBV_Test(request,status)) == -1)
			return -1;
	}while(!completed);

	switch(req->type)
	{
		case REQUEST_SEND: 
		{
			if(RemoveIBVRequest(&requestSendList,req) != 0)
				return -1;
		}break;
		case REQUEST_SEND_RDMA_WRITE:
		case REQUEST_SEND_SYNC:
		{
			if(RemoveIBVRequest(&requestSendList,req) != 0)
				return -1;
		}break;
		case REQUEST_RECV:
		{
			if(RemoveIBVRequest(&requestRecvList,req) != 0)
				return -1;
		}break;
		default: 
		{
			fprintf(stderr,"Rank %u->IBV_Wait(): Invalid request (%u)\n",rank,req->type);
			return -1;
		}
	}
	return 0;
}

int IBV_Test(ibv_request_t *request,ibv_status_t *status)
{
	IBV_Buffer *buf = NULL;
	ibv_request_t req = *request;

	if(checkCQ(POLL_CQ_RATE) == -1)
		return -1;

	switch(req->type)
	{
		case REQUEST_SEND: 
		{
			if(req->completed)
				return 1;

			return 0;
		}break;

		case REQUEST_SEND_RDMA_WRITE:
		case REQUEST_SEND_SYNC:
		{
			if(req->completed)
				return 1;

			return 0;
		}break;

		case REQUEST_RECV:
		{
			int rankSrc=req->header[0];

			if(req->completed)
				break;

			if(rankSrc == rank)
				return 0;

			/* A receive that has answered a RNDZV_START waits for the end of that rendezvous and for nothing else */
			buf = req->header[3] == RNDZV_END ? BuscarBufferRecvEnd(&poolRecepcion[rankSrc],req->id) : FindMessage(rankSrc,req->header);

			if(buf!=NULL)
			{
				req->header[0]=*((uint16_t*)(buf->addr));
				req->header[1]=*((uint16_t*)(buf->addr+(HEADER_FIELD_SIZE)));
				uint16_t msgType=*((uint16_t*)(buf->addr+(3*HEADER_FIELD_SIZE)));
				req->header[3]=msgType & IBVX_TYPE_MASK;

				switch (req->header[3])
				{
					case EAGER:
					case EAGER_SYNC:
					{
						if(CompleteEager(req,buf,msgType) == -1)
							return -1;
					}break;

					case RNDZV_START:
					{
						#ifdef DEBUG3
						fprintf(stderr,"Rank %u->IBV_Test(): RNDZV_START found!, buf_id=%lu rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,req->id,req->header[0],rank,req->header[1],req->header[2],req->header[3],req->bytes);
						#endif

						if(Rndzv_Reply(buf,req->header,req) == -1)
							return -1;
					}break;

					case RNDZV_END:
					{
						req->completed=1;

						if(req->owns_buffer)
							req->sink(req->sink_arg,req->buffer,req->bytes);

						#ifdef DEBUG3
						fprintf(stderr,"Rank %u->IBV_Test(): RNDZV_END received!, rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,req->header[0],rank,req->header[1],req->header[2],req->header[3],req->bytes);
						#endif

						if(ibvx_rcache == 0)
                                        		{
	                                                if(DeregisterMR(req->ibv_buf.mr) == -1)
								return -1;
                        		                }

						if(req->owns_buffer)
						{
							IBV_PutCopyBuffer(req->buffer);
							req->buffer=NULL;
							req->owns_buffer=0;
						}
					}break;

					default: 
					{
						fprintf(stderr,"Rank %u->IBV_Test(): Error in message header-> message type unknown (%u)\n",rank,req->header[3]);
						return -1;
					}
				}
				
				if(RepostRecvBuffer(req->header[0],buf) == -1)
					return -1;

			}
		}break;

		default: 
		{
			fprintf(stderr,"Rank %u->IBV_Test(): Invalid request (%u)\n",rank,req->type);
			return -1;
		}
	}

	if(status != NULL && req->completed)
	{
		status->rankSrc=req->header[0];
		status->tag=req->header[1];
		status->bytes=req->bytes;
		status->msg_bytes=(req->type == REQUEST_RECV) ? req->msg_bytes : req->bytes;
		status->objects=(req->type == REQUEST_RECV && req->objects >= 0) ? req->objects : 0;
	}
	return req->completed;
}

int IBV_Send(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context)
{
	ibv_request_t request;

	if(IBV_Isend(buffer,size,rankDst,tag,context,&request) == -1)
		return -1;

	if(IBV_Wait(&request,NULL)==-1)
		return -1;

	return 0;
}

int IBV_Ssend(void *buffer,uint32_t size,uint16_t rankDst,uint16_t tag,uint16_t context)
{
	ibv_request_t request;

	if(IBV_Issend(buffer,size,rankDst,tag,context,&request) == -1)
		return -1;

	if(IBV_Wait(&request,NULL)==-1)
		return -1;

	return 0;
}


int IBV_Recv(void *buffer,uint32_t size,uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status)
{
	ibv_request_t request;
	
	if(IBV_Irecv(buffer,size,rankSrc,tag,context,&request) == -1)
		return -1;

	if(IBV_Wait(&request,status)==-1) 
		return -1;
	
	return 0;
}

int IBV_Iprobe(uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status)
{
	IBV_Request request;
	IBV_Buffer *buffer = NULL;

	request.header[0]=rankSrc;
	request.header[1]=tag;
	request.header[2]=context;

	if(rankSrc == rank || rankSrc == IBVX_ANY_RANK)
	{
		request.buffer=NULL;
		request.sink=NULL;
		request.type=REQUEST_RECV;
		request.completed=0;

		if(manageLocalComunication(&request)==-1)
			return -1;
		
		if(request.completed)
		{
			if(status!=NULL)
			{
				status->rankSrc=rank;
				status->tag=request.header[1];
				status->bytes=request.bytes;
				status->objects=request.objects >= 0 ? request.objects : 0;
			}
			#ifdef DEBUG3
			fprintf(stderr,"Rank %u->Iprobe completed!, size %u bytes rankSrc %u tag %u context %u\n",rank,request.bytes-HEADER_SIZE,rankSrc,tag,context);
			#endif
			return 1;
		}
		
		if(rankSrc == rank)
			return 0;
	}
	
	if(checkCQ(POLL_CQ_RATE) == -1)
		return -1;
		
	if((buffer=FindMessage(rankSrc,request.header))!=NULL)
	{
		if(status!=NULL)
		{
			status->rankSrc=*((uint16_t*)(buffer->addr));
			status->tag=*((uint16_t*)(buffer->addr+(HEADER_FIELD_SIZE)));
			uint16_t msgType=*((uint16_t*)(buffer->addr+(3*HEADER_FIELD_SIZE)));
			int objectsMsg=(msgType & IBVX_OBJECTS_FLAG) != 0;
			request.header[3]=msgType & IBVX_TYPE_MASK;
			status->objects=0;

			if(request.header[3] != RNDZV_START)
			{
				uint32_t lead=HEADER_SIZE+(request.header[3] == EAGER_SYNC ? EAGER_SYNC_FIELD_SIZE : 0);

				status->bytes=buffer->bytes-lead-(objectsMsg ? OBJECTS_FIELD_SIZE : 0);

				if(objectsMsg)
					status->objects=*((uint32_t*)((buffer->addr)+lead));
			}
			else
			{
				status->bytes=*((uint32_t*)((buffer->addr)+HEADER_SIZE+sizeof(uint32_t)));

				if(objectsMsg)
					status->objects=*((uint32_t*)((buffer->addr)+HEADER_SIZE+2*sizeof(uint32_t)));
			}
		}

		#ifdef DEBUG3
		fprintf(stderr,"Rank %u->Iprobe completed!, buf_id %lu size %u bytes rankSrc %u tag %u context %u in buffer pos %u\n",rank,buffer->id,status != NULL ? status->bytes : (uint32_t)(buffer->bytes-HEADER_SIZE),rankSrc,tag,context,buffer->pos);
		#endif
		return 1;
	}
	return 0;
}

int IBV_Probe(uint16_t rankSrc,uint16_t tag,uint16_t context,ibv_status_t *status)
{
	int rc = 0;

	do
	{
		if((rc=IBV_Iprobe(rankSrc,tag,context,status)) == -1)
			return -1;
	}while(rc == 0);

	return 1;
}

/******************************************************************************/
/*************************** FUNCIONES AUXILIARES *****************************/
/******************************************************************************/
static inline IBV_Buffer* GetSendBuffer(uint32_t size, int *inline_flag)
{
	IBV_Buffer *buf = NULL;

        if(max_inline_data_value > 0 && size <= max_inline_data_value)
        {
                buf = &poolEnvio.inline_buffer;
                *inline_flag = IBVX_FLAG_SEND_INLINE;
	}
	else
	{
		/* A small message that the device cannot send inline goes in a small buffer */
		if((buf=ObtenerBufferLibre(controlPool && size <= IBVX_CONTROL_SLOT_SIZE ? &poolControl : &poolEnvio)) == NULL)
			return NULL;

                *inline_flag = IBVX_FLAG_SEND_NO_INLINE;
        }

	return buf;
}

static inline int GetSendWR(uint16_t rankDst)
{
	if(nsend_wr[rankDst]+1 == max_nsend_wr)
        {
        	#ifdef DEBUG_CQ
                fprintf(stderr,"Rank %u->GetSendWR: nsend_wr[%u]=%d, flushing CQ...\n",rank,rankDst,nsend_wr[rankDst]);
                #endif
                
                do
                {
                	if(checkCQ(POLL_CQ_RATE_MAX) == -1)
                        	return -1;
                }while(nsend_wr[rankDst]+1 == max_nsend_wr);
	}

	nsend_wr[rankDst]++;
	
	return 0;
}

int checkCQ(int num)
{
	struct ibv_wc wc[POLL_CQ_RATE_MAX];
	uint16_t rankSrc[POLL_CQ_RATE_MAX];
	uint32_t pos[POLL_CQ_RATE_MAX];
	uint64_t id;
	uint32_t send_pos;
	uint16_t rankDst;
	int rc = 0;
	int i = 0;
	int j = 0;
	int engine = 0;

	/* Poll the queue of completed WRs */
	rc=pollCQ(cq,num,wc);

	if(rc == -1)
		return -1;

	if(rc != 0)
	{
		for(i=0;i<rc;i++)
		{
			switch(wc[i].opcode)
			{
				case IBV_WC_RDMA_WRITE:
				{
					IBV_Request *req = NULL;

					if((req=BuscarIBVRequestByID(&requestSendList,wc[i].wr_id))==NULL)
					{
						fprintf(stderr,"Rank %u->checkCQ(): IBV_WC_RDMA_WRITE not found in requestSendList (wr_id %lu)\n",rank,(unsigned long)wc[i].wr_id);
						return -1;
					}
					req->completed=1;

					// Decrement the WR send counter for this rank
					nsend_wr[req->peer_rank]--;

					#ifdef DEBUG_CQ
					fprintf(stderr,"Rank %u->checkCQ(): IBV_WC_RDMA_WRITE completed with wr_id %lu, nsend_wr[%u]=%d\n",rank,wc[i].wr_id);
					#endif

					if(ibvx_rcache == 0)
        				{
						if(DeregisterMR(req->ibv_buf.mr) == -1)
				                        return -1;
					}
				}break;

				case IBV_WC_SEND:
				{
					// The wr_id contents the position of the buffer in the send pool as well as the rank destination of the message
					IBVBUFFER_GET_POS(wc[i].wr_id, send_pos)
					IBVBUFFER_GET_RANK(wc[i].wr_id, rankDst)

					// Decrement the WR send counter for this rank
					nsend_wr[rankDst]--;

					#ifdef DEBUG_CQ
					fprintf(stderr,"Rank %u->checkCQ(): IBV_WC_SEND completed with wr_id 0x%x (pos %u, rankDst %u), nsend_wr[%u]=%d\n",rank,wc[i].wr_id,send_pos,rankDst,rankDst,nsend_wr[rankDst]);
					#endif

					if(send_pos != UINT32_MAX)
                                        {
						if(DevolverBuffer((wc[i].wr_id & IBVBUFFER_CONTROL_FLAG) ? &poolControl : &poolEnvio,send_pos) == -1)
							return -1;
					}
				}break;

				case IBV_WC_RECV:
				{
					// The wr_id contents the position of the buffer in the recv pool as well as the rank source of the message
					IBVBUFFER_GET_POS(wc[i].wr_id, pos[j])
					IBVBUFFER_GET_RANK(wc[i].wr_id, rankSrc[j])

					#ifdef DEBUG_CQ
					fprintf(stderr,"Rank %u->checkCQ(): IBV_WC_RECV completed with wr_id 0x%x (pos %u, rankSrc %u)\n",rank,wc[i].wr_id,pos[j],rankSrc[j]);
					#endif

					if(MarcarBufferRecvCompleted(&poolRecepcion[rankSrc[j]],pos[j],wc[i].byte_len)==-1)
						return -1;

					if(!engine)
					{
						uint16_t type=*((uint16_t*)(poolRecepcion[rankSrc[j]].buffers[pos[j]].addr+(3*HEADER_FIELD_SIZE)));

						type&=IBVX_TYPE_MASK;

						if(type==RNDZV_START || type==RNDZV_REPLY || type==EAGER_ACK)
							engine=1;
					}
					j++;
				}break;

				default: 
				{
					fprintf(stderr,"Rank %u->checkCQ(): Operation code unknown: %d\n",rank,wc[i].opcode);
					return -1;
				}
			}
		}

		/* PROGRESS_ENGINE -> Handling of the control messages */
		for(i=0;engine && i<j;i++)
		{
			IBV_Buffer *aux = NULL;
			IBV_Header header;
			int devolver = 0;
			header[3]=*((uint16_t*)(poolRecepcion[rankSrc[i]].buffers[pos[i]].addr+(3*HEADER_FIELD_SIZE))) & IBVX_TYPE_MASK;

			if(header[3] == RNDZV_START)
			{
				IBV_Buffer *buf = &poolRecepcion[rankSrc[i]].buffers[pos[i]];
				IBV_Request *req = NULL;
				header[0] = rankSrc[i];
				header[1] = *((uint16_t*)(poolRecepcion[rankSrc[i]].buffers[pos[i]].addr+(HEADER_FIELD_SIZE)));
				header[2] = *((uint16_t*)(poolRecepcion[rankSrc[i]].buffers[pos[i]].addr+(2*HEADER_FIELD_SIZE)));

                		/* Search the list of pending REQUEST_RECV */
		                /*
		                 * An earlier message of the same source that this receive also matches goes first (MPI-1.3 3.5: the messages of a source, tag and context are received in the order that they
		                 * were sent). The engine does not answer the eager messages, so one of them may be in the pool: then the start stays there and the receive finds the messages in order when it is tested.
		                 */
		                if((req=BuscarIBVRequest(&requestRecvList,header)) != NULL && BuscarBufferRecvCompleted(&poolRecepcion[rankSrc[i]],req->header) == buf)
				{
					if(Rndzv_Reply(buf,header,req) == -1)
						return -1;

					devolver = 1;
				}
			}
			else if(header[3] == EAGER_ACK)
			{
				IBV_Request *sent = NULL;
				uint32_t req_id = *((uint32_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE));

				devolver = 1;

				if((sent=BuscarIBVRequestByID(&requestSendList,req_id)) == NULL || sent->type != REQUEST_SEND_SYNC)
				{
					fprintf(stderr,"Rank %u->checkCQ(): EAGER_ACK from rank %u for an unknown synchronous send (req_id %u)\n",rank,rankSrc[i],req_id);
					return -1;
				}

				sent->completed=1;
			}
			else if(header[3] == RNDZV_REPLY)
			{
				uint32_t req_id;
				uint64_t addr = 0;
				uint32_t rkey = 0;
				uint32_t limit = 0;
				uint32_t recv_id = 0;
				devolver = 1;
				
				/* Get the virtual address and the remote key */
				req_id = *((uint32_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE));
			        addr = *((uint64_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE+sizeof(req_id)));
			        rkey = *((uint32_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE+sizeof(req_id)+sizeof(addr)));
				limit = *((uint32_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE+sizeof(req_id)+sizeof(addr)+sizeof(rkey)));
				recv_id = *((uint32_t*)((poolRecepcion[rankSrc[i]].buffers[pos[i]].addr)+HEADER_SIZE+sizeof(req_id)+sizeof(addr)+sizeof(rkey)+sizeof(limit)));

				#ifdef DEBUG3
				fprintf(stderr,"Rank %u->checkCQ(): RNDZV_REPLY from rank %u req_id %u addr 0x%ld rkey 0x%x\n",rank,rankSrc[i],req_id,addr,rkey);
				#endif

				/* RDMA_Write and RNDZV_END */
				if(RDMA_Write(rankSrc[i],req_id,addr,rkey,limit,recv_id) == -1)
					return -1;
			}
			if(devolver)
			{
				if(DevolverBuffer(&poolRecepcion[rankSrc[i]],pos[i]) == -1)
					return -1;

				if((aux=ObtenerBufferLibre(&poolRecepcion[rankSrc[i]]))!=NULL)
				{
					IBVBUFFER_SET_ID(id, aux->pos, rankSrc[i])

					if(Recv(qps[rankSrc[i]],aux->addr,aux->size,id,aux->mr->lkey)==-1)
						return -1;

					#ifdef DEBUG5
					fprintf(stderr,"Rank %u->checkCQ(): Put buffer buf_pos=%u with buf_id=%lu wr_id 0x%x in QP rank %u\n",rank,aux->pos,aux->id,id,rankSrc[i]);
					#endif
				}
			}
		}

		for(i=0;i<j;i++)
			if(DrainUnexpected(rankSrc[i]) == -1)
				return -1;
	}
	return rc;
}

static inline int RDMA_Write(uint16_t rankDst,uint32_t requestID,uint64_t remoteBuffer,uint32_t rkey,uint32_t limit,uint32_t remoteRequestID)
{
	IBV_Request *req = NULL;
	IBV_Buffer *bufSend = NULL;
	uint64_t id;
	uint32_t length;

	if((req=BuscarIBVRequestByID(&requestSendList,requestID))==NULL)
	{
		fprintf(stderr,"Rank %u->RDMA_Write(): REQUEST_SEND_RDMA_WRITE not found in requestSendList (req_id %u)\n",rank,requestID);
		return -1;
	}

        if(GetSendWR(rankDst) == -1)
                return -1;
			
	/* The receiver says how much it can take: the rest of a message that is longer than its receive is not sent */
	length = req->ibv_buf.size < limit ? req->ibv_buf.size : limit;

	/* RDMA Write */
	if(RDMA(qps[rankDst],req->ibv_buf.addr,length,requestID,req->ibv_buf.mr->lkey,remoteBuffer,rkey,IBVX_OP_RDMA_WRITE,IBVX_FLAG_SEND_NO_FENCE,IBVX_FLAG_SEND_NO_INLINE) == -1)
		return -1;
	
	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->RDMA_Write(): req_id %u a rank %u addr=0x%ld rkey=0x%x tag %u context %u size %u bytes\n",rank,requestID,rankDst,remoteBuffer,rkey,req->header[1],req->header[2],req->ibv_buf.size);
	#endif

	/* RNDZV END */
	req->header[3]=RNDZV_END;
	uint32_t totalSize = RNDZV_END_MSG_SIZE;
	int inline_flag;

	if ((bufSend = GetSendBuffer(totalSize, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id, bufSend, rankDst)

        if(GetSendWR(rankDst) == -1)
                return -1;

	if(memcmp(req->header,bufSend->addr,HEADER_SIZE) != 0)
		memcpy(bufSend->addr,req->header,HEADER_SIZE);

	*((uint32_t*)((bufSend->addr)+HEADER_SIZE)) = remoteRequestID;

	if(Send(qps[rankDst],bufSend->addr,totalSize,id,bufSend->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;
	/* END RNDZV END */
	
	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->RDMA_Write(): RNDZV_END req_id %u to rank %u tag %u context %u size %u bytes\n",rank,requestID,rankDst,req->header[1],req->header[2],req->ibv_buf.size);
	#endif

	return 0;
}

static inline int Rndzv_Reply(IBV_Buffer *buffer,IBV_Header header,IBV_Request *req)
{
	uint32_t size=0;
	uint32_t id;
	uint64_t id_buf;
	IBV_Buffer *bufSend = NULL;
	IBV_Header headerReply;

	id=*((uint32_t*)((buffer->addr)+HEADER_SIZE));
	size=*((uint32_t*)((buffer->addr)+HEADER_SIZE+sizeof(id)));

	if(*((uint16_t*)((buffer->addr)+(3*HEADER_FIELD_SIZE))) & IBVX_OBJECTS_FLAG)
		req->objects=*((uint32_t*)((buffer->addr)+HEADER_SIZE+sizeof(id)+sizeof(size)));

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->Rndzv_Reply(): RNDZV_START found!,req_id %u rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,id,header[0],rank,header[1],header[2],header[3],size);	
	fprintf(stderr,"Rank %u->Rndzv_Reply(): requestRecvList req_id %u: rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,req->id,req->header[0],rank,req->header[1],req->header[2],req->header[3],req->bytes);
	#endif
	
	/* req->bytes is the room of the receive: a longer message is truncated, and the sender is told to write only what fits */
	uint32_t fits = size < req->bytes ? size : req->bytes;

	/* A receive with a sink has no buffer: the sender writes to registered memory of the pool of copies, and the sink gets it at the end of the rendezvous */
	if(req->sink != NULL)
	{
		if((req->buffer=IBV_GetCopyBuffer(req->bytes)) == NULL)
			return -1;

		req->owns_buffer=1;
	}

	if(ibvx_rcache == 1)
	{
		/* Check whether the buffer is registered */
		if((req->ibv_buf.mr=IBVBufferRegistrado(&RDMACache,req->buffer,fits)) == NULL)
		{
			/* Register the receive buffer */
			if((req->ibv_buf.mr=RegisterMR(pd,req->buffer,req->bytes)) == NULL)
				return -1;

			/* Put the registered buffer in the cache */
			if(InsertarIBVBufferCache(&RDMACache,req->buffer,req->bytes,req->ibv_buf.mr)==NULL)
				return -1;

			#ifdef DEBUG6
			fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes NOT registered, it was registered with: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,req->buffer,size,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
			#endif
		}
		#ifdef DEBUG6
		else
                        fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes already registered: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,req->buffer,req->bytes,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
		#endif
	}
	else
	{
		/* Register the receive buffer */
                if((req->ibv_buf.mr=RegisterMR(pd,req->buffer,req->bytes)) == NULL)
                	return -1;

		#ifdef DEBUG6
		fprintf(stderr,"Rank %u->Buffer IBV addr 0x%p size %u bytes NOT registered, it was registered with: addr 0x%p size %u bytes lkey 0x%x rkey 0x%x\n",rank,req->buffer,size,req->ibv_buf.mr->addr,size,req->ibv_buf.mr->lkey,req->ibv_buf.mr->rkey);
                #endif
	}

	req->msg_bytes=size;
	req->bytes=fits;
	req->protocol=RENDEZVOUS_PROTOCOL;
	req->header[3]=RNDZV_END;
	req->header[0]=header[0];
	req->header[1]=header[1];
	
	/* RNDZV_REPLY */
	headerReply[0]=rank;
	headerReply[1]=header[2];
	headerReply[2]=header[3];
	headerReply[3]=RNDZV_REPLY;
	
	uint32_t totalSize = RNDZV_REPLY_MSG_SIZE;
	int inline_flag;

	if ((bufSend = GetSendBuffer(totalSize, &inline_flag)) == NULL)
		return -1;

	IBVBUFFER_SET_SEND_ID(id_buf, bufSend, header[0])

        if(GetSendWR(header[0]) == -1)
                return -1;

	if(memcmp(headerReply,bufSend->addr,HEADER_SIZE) != 0)
		memcpy(bufSend->addr,headerReply,HEADER_SIZE);

 	*((uint32_t*)((bufSend->addr)+HEADER_SIZE)) = id;
        *((uint64_t*)((bufSend->addr)+HEADER_SIZE+sizeof(id))) = (uint64_t)req->ibv_buf.mr->addr;
        *((uint32_t*)((bufSend->addr)+HEADER_SIZE+sizeof(id)+sizeof(uint64_t))) = req->ibv_buf.mr->rkey;
	*((uint32_t*)((bufSend->addr)+HEADER_SIZE+sizeof(id)+sizeof(uint64_t)+sizeof(uint32_t))) = fits;
	*((uint32_t*)((bufSend->addr)+HEADER_SIZE+sizeof(id)+sizeof(uint64_t)+2*sizeof(uint32_t))) = req->id;

	if(Send(qps[header[0]],bufSend->addr,totalSize,id_buf,bufSend->mr->lkey,IBVX_FLAG_SEND_NO_FENCE,inline_flag)==-1)
		return -1;
	/* END RNDZV_REPLY */
	
	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->Rndzv_Reply(): RNDZV_REPLY to rank %u tag %u context %u size %u bytes req_id %u addr=0x%p rkey 0x%x\n",rank,header[0],headerReply[1],headerReply[2],size,id,req->ibv_buf.mr->addr,req->ibv_buf.mr->rkey);
	#endif

	return 0;
}


/* A probe has neither a buffer nor a sink: it only looks at a message */
static inline int isProbe(const IBV_Request *request)
{
	return request->buffer == NULL && request->sink == NULL;
}

/* The data of a message from this process go to the receive: to its sink, from the buffer of the sender, or to its buffer */
static inline void deliverLocal(IBV_Request *receive,const void *data,uint32_t bytes)
{
	if(receive->sink != NULL)
		receive->sink(receive->sink_arg,data,bytes);
	else
		memcpy(receive->buffer,data,bytes);
}

static inline int manageLocalComunication(IBV_Request *request)
{
	IBV_Request *actual = NULL;

	switch(request->type)
	{
		case REQUEST_SEND:
		{
			actual = requestRecvList.first;

			while(actual != NULL)
			{
				if(!actual->completed && (actual->header[0] == rank || actual->header[0] == IBVX_ANY_RANK) && (actual->header[1] == request->header[1] || actual->header[1] == IBVX_ANY_TAG) && actual->header[2] == request->header[2])
				{
					/* actual->bytes is the room of the receive that was posted */
					uint32_t fits = request->bytes < actual->bytes ? request->bytes : actual->bytes;

					deliverLocal(actual,request->buffer,fits);
					request->completed=1;
					actual->completed=1;
					actual->header[0]=rank;
					actual->header[1]=request->header[1];
					actual->msg_bytes=request->bytes;
					actual->objects=request->objects;
					actual->bytes=fits;

					#ifdef DEBUG3
					fprintf(stderr,"Rank %u->Local send completed!, rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,request->header[0],request->header[0],request->header[1],request->header[2],request->header[3],request->bytes);
					#endif
					return 1;
				}
				actual=actual->next;
			}
		}break;

		case REQUEST_RECV:
		{
			actual = requestSendList.first;

			while(actual != NULL)
			{
				/* Only a send to this process is for a receive here: the list has also the pending sends to the other processes, which a receive from any source must not take */
				if(!actual->completed && actual->header[0] == IBVX_SELF_SEND && (actual->header[1] == request->header[1] || request->header[1] == IBVX_ANY_TAG) && actual->header[2] == request->header[2])
				{
					request->completed=1;

					/* A probe only looks at the message: the receive that comes after has to find it */
					if(!isProbe(request))
						actual->completed=1;

					request->header[0]=rank;
					request->header[1]=actual->header[1];
					request->msg_bytes=actual->bytes;
					request->objects=actual->objects;

					/* If it was reached through an IBV_Iprobe, request->bytes is not the room of a receive */
					if(!isProbe(request))
					{
						if(actual->bytes < request->bytes)
							request->bytes=actual->bytes;

						deliverLocal(request,actual->buffer,request->bytes);
					}
					else
						request->bytes=actual->bytes;
					
					#ifdef DEBUG3
					fprintf(stderr,"Rank %u->Local recv completed!, rankSrc %u rankDst %u tag %u context %u type %u size %u bytes\n",rank,request->header[0],request->header[1],request->header[1],request->header[2],request->header[3],request->bytes);
					#endif
					return 1;
				}
				actual=actual->next;
			}
		}break;

		default:
		{
			fprintf(stderr,"Rank %u->manageLocalComunication(): Error. Invalid request type!: %u\n",rank,request->type);
			return -1;
		}
	}
	return 0;
}

static int IBV_Context()
{
	#ifdef DEBUG_CONN_LOOP
	double t1,t2,time;
	#endif
	
	#ifdef DEBUG_CONN_LOOP
	t1 = dclock_sec();
	#endif

	if((rdma_device = SetupContext(context,ib_port)) == -1)
		return -1;

	if((ibvx_init == IBVX_TCP_INIT_V1 || ibvx_init == IBVX_TCP_INIT_V2 || ibvx_init == IBVX_TCP_INIT_V3) && (rdma_device == IBVX_RDMA_IWARP_DEVICE))
	{
		fprintf(stderr,"Rank %u->RDMA_CM connection management must be used with iWARP devices\n",rank);
		return -1;
	}

        /* Create a PD */
        if((pd=CreatePD(context)) == NULL)
                return -1;

        /* Get the attributes of the RDMA device  */
        if(GetRDMADeviceAttributes(context,&atributosRDMA) == -1)
                return -1;

        if(GetPortAttributes(context,ib_port,&atributosPort) == -1)
                return -1;

	/*
	* If the maximum CQ capacity size is used (atributosRDMA.max_cqe), then 
	* CQ creation takes VERY long time. It is better to make an estimation
	* of the needed capacity. 
	*/
	int cqe = (nprocs*max_nsend_wr) + (nprocs*max_nrecv_wr);

	if (cqe > atributosRDMA.max_cqe)
		cqe = atributosRDMA.max_cqe;

        /* Create a CQ */
        if((cq=CreateCQ(context,cqe)) == NULL)
                return -1;

	if(max_inline_data_value >= 0)
		max_inline_data_value = GetMaxInlineDataValue(context, pd, max_inline_data_value);

	rdma_device_name = context->device->name;

	#ifdef DEBUG_CONN_LOOP
	t2 = dclock_sec();
	time = ( t2 > t1 ? t2 - t1 : 0.0 );
	fprintf(stderr,"Rank %u->IBV_Init_TCP(): IBV_Context creation time %4.6f seconds\n",rank,time);
	#endif

        return 0;
}

static int TCP_Connecting_Loop_v1(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data)
{
        int i,j;
        int sl = -1;
        int ss;
        int temp;
        socklen_t address_size = sizeof(struct sockaddr);
	struct sockaddr_storage their_addr;
        IBV_TCP_Conn_Data data_temp;
	#ifdef DEBUG7
	char rgid[33];
	#endif

	#ifdef DEBUG7
	if(rank == 0)
	        fprintf(stderr,"Rank %u->Connecting Loop v2\n",rank);
        #endif

        /* Listening socket */
        if(rank != nprocs-1) 
	{
		/* Listening socket */
		if((sl=createSocketTCP(NULL,ports[rank],1)) == -1)
                        return -1;
	}

        for(i=0;i<nprocs;i++)
        {
                if(rank == i)
                {
                        /* Receive the data of the other processes */
                        for(j=i;j<nprocs-1;j++)
                        {
				if((temp=accept(sl,(struct sockaddr *)&their_addr,&address_size)) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v2: accept");
                                        return -1;
                                }

                                /* Receive the data */
                                if (recv(temp,&data_temp,sizeof(IBV_TCP_Conn_Data),MSG_WAITALL) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v2: recv");
                                        return -1;
                                }
                                conn_data[data_temp.rank].rank = data_temp.rank;
                                conn_data[data_temp.rank].lid = data_temp.lid;
                                conn_data[data_temp.rank].qp_num = data_temp.qp_num;
                                conn_data[data_temp.rank].mtu = data_temp.mtu;
				conn_data[data_temp.rank].gid = data_temp.gid;
                                conn_data[data_temp.rank].gid_index = data_temp.gid_index;

                                #ifdef DEBUG7
                                inet_ntop(AF_INET6, &conn_data[data_temp.rank].gid, rgid, sizeof rgid);
                                fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v2: Connection from rank %u: LID %u, Active MTU %u, QPN 0x%x, GID %s, GID index %u\n",rank,conn_data[data_temp.rank].rank,conn_data[data_temp.rank].lid,ConvertEnumMTU(conn_data[data_temp.rank].mtu),conn_data[data_temp.rank].qp_num,rgid,conn_data[data_temp.rank].gid_index);
                                #endif

	                        if((qps[data_temp.rank] = CreateQP_RC(pd,cq,cq,ib_port)) == NULL)
        	                        return -1;

                	        my_data.qp_num = qps[data_temp.rank]->qp_num;

				/* Send its data to process data_temp.rank */
                                if(send(temp,&my_data,sizeof(IBV_TCP_Conn_Data),0) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v2: send");
                                        return -1;
                                }
                                close(temp);
                        }

                        if(rank != nprocs-1)
				close(sl);
                }
                else if(rank > i)
                {
                        if((qps[i] = CreateQP_RC(pd,cq,cq,ib_port)) == NULL)
                                return -1;

                        my_data.qp_num = qps[i]->qp_num;

			#ifdef DEBUG7
			fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v2: Connecting to rank %u (%s:%d)\n",rank,i,process[i],ports[i]);
			#endif

			if((ss=createSocketTCP(process[i],ports[i],0)) == -1)
	                        return -1;

                        /* Send its data to process i */
                        if (send(ss,&my_data,sizeof(IBV_TCP_Conn_Data),0) == -1)
                        {
                                perror ("TCP_Connecting_Loop_v2: send");
                                return -1;
			}

			if (recv(ss,&data_temp,sizeof(IBV_TCP_Conn_Data),MSG_WAITALL) == -1)
                        {
                                perror ("TCP_Connecting_Loop_v2: recv");
                                return -1;
                        }

			conn_data[data_temp.rank].rank = data_temp.rank;
                        conn_data[data_temp.rank].lid = data_temp.lid;
                        conn_data[data_temp.rank].qp_num = data_temp.qp_num;
                        conn_data[data_temp.rank].mtu = data_temp.mtu;
			conn_data[data_temp.rank].gid = data_temp.gid;
                        conn_data[data_temp.rank].gid_index = data_temp.gid_index;

			#ifdef DEBUG7
                        inet_ntop(AF_INET6, &conn_data[data_temp.rank].gid, rgid, sizeof rgid);
                        fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v2: Connection from rank %u: LID %u, Active MTU %u, QPN 0x%x, GID %s, GID index %u\n",rank,conn_data[data_temp.rank].rank,conn_data[data_temp.rank].lid,ConvertEnumMTU(conn_data[data_temp.rank].mtu),conn_data[data_temp.rank].qp_num,rgid,conn_data[data_temp.rank].gid_index);
                        #endif

                        close(ss);
                }
	}
        return 0;
}

static int TCP_Connecting_Loop_v2(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data)
{
        int i,j;
        int sl = -1;
        int ss;
        int temp;
        socklen_t address_size = sizeof(struct sockaddr);
	struct sockaddr_storage their_addr;
        char fin[1];
        IBV_TCP_Conn_Data data_temp;
	#ifdef DEBUG7
	char rgid[33];
	#endif

	#ifdef DEBUG7
        if(rank == 0)
		fprintf(stderr,"Rank %u->Connecting Loop v1\n",rank);
        #endif

        /* Listening socket */
	if((sl=createSocketTCP(NULL,ports[rank],1)) == -1)
        	return -1;

        for(i=0;i<nprocs;i++)
        {
                if(rank==i)
                {
                        /* Receive the data of the other processes */
                        for(j=0;j<nprocs-1;j++)
                        {
                                if((temp=accept(sl,(struct sockaddr *)&their_addr,&address_size)) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v1: accept");
                                        return -1;
                                }

                                /* Receive the data */
                                if (recv(temp,&data_temp,sizeof(IBV_TCP_Conn_Data),MSG_WAITALL) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v1: recv");
                                        return -1;
                                }
                                conn_data[data_temp.rank].rank = data_temp.rank;
                                conn_data[data_temp.rank].lid = data_temp.lid;
                                conn_data[data_temp.rank].qp_num = data_temp.qp_num;
                                conn_data[data_temp.rank].mtu = data_temp.mtu;
				conn_data[data_temp.rank].gid = data_temp.gid;
				conn_data[data_temp.rank].gid_index = data_temp.gid_index;

				#ifdef DEBUG7
                                inet_ntop(AF_INET6, &conn_data[data_temp.rank].gid, rgid, sizeof rgid);
                                fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v1: Connection from rank %u: LID %u, Active MTU %u, QPN 0x%x, GID %s, GID index %u\n",rank,conn_data[data_temp.rank].rank,conn_data[data_temp.rank].lid,ConvertEnumMTU(conn_data[data_temp.rank].mtu),conn_data[data_temp.rank].qp_num,rgid,conn_data[data_temp.rank].gid_index);
                                #endif

                                if(send(temp,fin,sizeof(fin),0) == -1)
                                {
                                        perror("TCP_Connecting_Loop_v1: send");
                                        return -1;
                                }
                                close(temp);
                        }
                        close(sl);
                }
                else
                {
                        if((qps[i] = CreateQP_RC(pd,cq,cq,ib_port)) == NULL)
                                return -1;

                        my_data.qp_num = qps[i]->qp_num;

			#ifdef DEBUG7
                        fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v1: Connecting to rank %u (%s:%d)\n",rank,i,process[i],ports[i]);
                        #endif

			if((ss=createSocketTCP(process[i],ports[i],0)) == -1)
                        	return -1;

                        /* Send its data to process i */
                        if (send(ss,&my_data,sizeof(IBV_TCP_Conn_Data),0) == -1)
                        {
                                perror ("TCP_Connecting_Loop_v1: send");
                                return -1;
                        }
                        if (recv(ss,fin,sizeof(fin),MSG_WAITALL) == -1)
                        {
                                perror ("TCP_Connecting_Loop_v1: recv");
                                return -1;
                        }
                        close(ss);
                }
        }
        return 0;
}

static int TCP_Connecting_Loop_v3(IBV_TCP_Conn_Data *conn_data, IBV_TCP_Conn_Data my_data)
{
        int i,j;
        int sl;
        int ss;
        int t;
        int *temp;
        int **qps_num = NULL;
        int *qps_num_aux;
        socklen_t address_size = sizeof(struct sockaddr);
	struct sockaddr_storage their_addr;
        IBV_TCP_Conn_Data data_temp;
        IBV_TCP_Conn_Data *conn_data_temp;
	#ifdef DEBUG7
	char rgid[33];
	#endif

        #ifdef DEBUG7
        if(rank == 0)
                fprintf(stderr,"Rank %u->Connecting Loop v3\n",rank);
        #endif

        conn_data[rank].rank = my_data.rank;
        conn_data[rank].lid = my_data.lid;
        conn_data[rank].mtu = my_data.mtu;

       	if((qps_num_aux=(int *)calloc(nprocs,sizeof(int))) == NULL)
        {
                perror("TCP_Connecting_Loop_v3: calloc");
                return -1;
        }

	if(rank == 0)
	{
		if((qps_num=(int **)calloc(nprocs,sizeof(int*))) == NULL)
        	{
                	perror("TCP_Connecting_Loop_v3: calloc");
	                return -1;
        	}
	}

        for(i=0;i<nprocs;i++)
        {
		if (rank == 0)
		{
			if((qps_num[i]=(int *)calloc(nprocs,sizeof(int))) == NULL)
                        {
                                perror("TCP_Connecting_Loop_v3: calloc");
                                return -1;
                        }
		}

                if(rank != i)
                {
                        if((qps[i] = CreateQP_RC(pd,cq,cq,ib_port)) == NULL)
                                return -1;

			if(rank == 0)
				qps_num[0][i] = qps[i]->qp_num;
			else
           			qps_num_aux[i] = qps[i]->qp_num;            
                }
        }

        if(rank == 0)
        {
                if((conn_data_temp=(IBV_TCP_Conn_Data*)calloc(nprocs,sizeof(IBV_TCP_Conn_Data))) == NULL)
                {
                        perror("TCP_Connecting_Loop_v3: calloc");
                        return -1;
                }

		conn_data_temp[0].rank = my_data.rank;
        	conn_data_temp[0].lid = my_data.lid;
        	conn_data_temp[0].mtu = my_data.mtu;
		conn_data_temp[0].gid = my_data.gid;
		conn_data_temp[0].gid_index = my_data.gid_index;

		/* Listening socket */
		if((sl=createSocketTCP(NULL,ports[rank],1)) == -1)
                        return -1;

                if((temp=(int *)calloc(nprocs,sizeof(int))) == NULL)
                {
                        perror("TCP_Connecting_Loop_v3: calloc");
                        return -1;
                }

                /* Receive the data of the other processes */
                for(i=1;i<nprocs;i++)
                {
			if((t=accept(sl,(struct sockaddr *)&their_addr,&address_size)) == -1)
                        {
                                perror("TCP_Connecting_Loop_v3: accept");
                                return -1;
                        }

                        /* Receive the data */
                        if (recv(t,&data_temp,sizeof(IBV_TCP_Conn_Data),MSG_WAITALL) == -1)
                        {
                                perror("TCP_Connecting_Loop_v3: recv (1)");
                                return -1;
                        }

                        conn_data_temp[data_temp.rank].rank = conn_data[data_temp.rank].rank = data_temp.rank;
                        conn_data_temp[data_temp.rank].lid = conn_data[data_temp.rank].lid = data_temp.lid;
                        conn_data_temp[data_temp.rank].qp_num = 0;
			conn_data[data_temp.rank].qp_num = data_temp.qp_num;
                        conn_data_temp[data_temp.rank].mtu = conn_data[data_temp.rank].mtu = data_temp.mtu;
			conn_data_temp[data_temp.rank].gid = conn_data[data_temp.rank].gid = data_temp.gid;
                        conn_data_temp[data_temp.rank].gid_index = conn_data[data_temp.rank].gid_index = data_temp.gid_index;
                        temp[data_temp.rank] = t;

			#ifdef DEBUG7
			inet_ntop(AF_INET6, &conn_data[data_temp.rank].gid, rgid, sizeof rgid);
			fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Connection from rank %u: LID %u, Active MTU %u, GID %s, GID index %u\n",rank,conn_data[data_temp.rank].rank,conn_data[data_temp.rank].lid,ConvertEnumMTU(conn_data[data_temp.rank].mtu),rgid,conn_data[data_temp.rank].gid_index);
			#endif

                        if (recv(t,qps_num_aux,sizeof(int)*nprocs,MSG_WAITALL) == -1)
                        {
                                perror("TCP_Connecting_Loop_v3: recv (2)");
                                return -1;
                        }

                        #ifdef DEBUG8
                        fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Received QPNs from rank %u: ",rank,data_temp.rank);
                        #endif
                        
			for (j = 0; j < nprocs; j++)
                        {
                                qps_num[data_temp.rank][j] = qps_num_aux[j];
                        	
				#ifdef DEBUG8
                                fprintf(stderr,"0x%x ",qps_num_aux[j]);
                        	#endif
                        }
                        #ifdef DEBUG8
                        fprintf(stderr,"\n");
                        #endif
                }

		close(sl);

                for(i=1;i<nprocs;i++)
                {
                        #ifdef DEBUG8
                        fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Sent QPNs to rank %u: ",rank,i);
                        #endif
                        
			for(j=0;j<nprocs;j++)
                        {
                                if(j!=i)
                                        conn_data_temp[j].qp_num = qps_num[j][i];

                                #ifdef DEBUG7
                                fprintf(stderr,"0x%x ",conn_data_temp[j].qp_num);
                                #endif
                        }

                        #ifdef DEBUG8
                        fprintf(stderr,"\n");
                       	#endif

			for(j=0;j<nprocs;j++)
			{
				/* Send to process i the connection data of process j */
                        	if(send(temp[i],&(conn_data_temp[j]),sizeof(IBV_TCP_Conn_Data),0) == -1)
	                        {
        	                        perror("TCP_Connecting_Loop_v3: send (1)");
                	                return -1;
                        	}
			}
			close(temp[i]);
                }

		for(i=0;i<nprocs;i++)
			free(qps_num[i]);

		free(qps_num);
                free(conn_data_temp);
                free(temp);
        }
        else
        {
                #ifdef DEBUG7
                fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Connecting to rank %u (%s:%d)\n",rank,0,process[0],ports[0]);
                #endif

		if((ss=createSocketTCP(process[0],ports[0],0)) == -1)
                        return -1;

                my_data.qp_num = qps[0]->qp_num;

                /* Send its data to process 0 */
                if (send(ss,&my_data,sizeof(IBV_TCP_Conn_Data),0) == -1)
                {
                        perror ("TCP_Connecting_Loop_v3: send (3)");
                        return -1;
                }

                if (send(ss,qps_num_aux,sizeof(int)*nprocs,0) == -1)
                {
                        perror("TCP_Connecting_Loop_v3: send (4)");
                        return -1;
                }
                
		/* Receive from process 0 all the connection data */
		for(j=0;j<nprocs;j++)
		{
			if (recv(ss,&(conn_data[j]),sizeof(IBV_TCP_Conn_Data),MSG_WAITALL) == -1)
	                {
        	               	perror ("TCP_Connecting_Loop_v3: recv (3)");
	        	        return -1;
        		}
		}

                #ifdef DEBUG7
                fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Received QPNs: ",rank);
                for (j = 0; j < nprocs; j++)
                        fprintf(stderr,"0x%x ",conn_data[j].qp_num);
                fprintf(stderr,"\n");
                #endif

                close(ss);
        }

        #ifdef DEBUG7
        for (i = 0; i < nprocs; i++)
        {
                if(i!=rank)
		{
			inet_ntop(AF_INET6, &conn_data[i].gid, rgid, sizeof rgid);
                        fprintf(stderr,"Rank %u->TCP_Connecting_Loop_v3: Data connection for Rank %u (%s): LID %u, Active MTU %u, QPN 0x%x, GID %s, GID index %u\n",rank,i,process[i],conn_data[i].lid,ConvertEnumMTU(conn_data[i].mtu),conn_data[i].qp_num,rgid,conn_data[i].gid_index);
		}
        }
        #endif
        
	free(qps_num_aux);

        return 0;
}
