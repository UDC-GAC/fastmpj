#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <sys/types.h>
#include <unistd.h>
#include <sys/socket.h>
#include <arpa/inet.h>
#include <netdb.h>
#include "es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.h"
#include "xxdev_mxmdev_const.h"
#include "fmpj_copy_pool.h"
#include "xxdev_mxmdev_req.h"

static JavaVM *jvm;

jclass   CL_xxdev_Status;
jclass	 CL_xxdev_mxmdev_MXMRequest;

jfieldID FID_xxdev_mxmdev_MXMRequest_handle;
jfieldID FID_xxdev_mxmdev_MXMRequest_pending;
jfieldID FID_xxdev_status_rank;
jfieldID FID_xxdev_status_tag;
jfieldID FID_xxdev_status_bytes;


JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
	JNIEnv *env;        
	jvm=vm; 

  	if (JNI_OK!=(*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_4))
    		exit(-1);

	return JNI_VERSION_1_4;
}


int rank;
int nprocs;
int initialized=0;
int mxm_tcp_socket;
int mxm_tcp_port;
int *client_socket = NULL;

mxm_h mxm_context;			/* MXM context */
mxm_ep_h mxm_ep;			/* My endpoint */
mxm_conn_h *mxm_peer_conn_h = NULL;	/* List of connection handlers */
mxm_mq_h mq;				/* Matched queue */
mxmdev_send_req_list mxm_send_reqs;	/* List of send requests */
mxmdev_recv_req_list mxm_recv_reqs;	/* List of recv requests */
mxmdev_connection_data *connection_data = NULL;	/* Connection data */

#if MXM_API < MXM_VERSION(2,0)
static int mxmdev_bcast_uuid(char *hostnameRoot, int rankRoot, unsigned long long *uuid);
static void mxmdev_get_ep_addr(mxmdev_connection_data *conn_data, mxm_ptl_id_t ptl_id);
#else
static void mxmdev_get_ep_addr(mxmdev_connection_data *conn_data);
#endif
static int sendConnectionData(mxmdev_connection_data my_connection_data,mxmdev_connection_data *connection_data,char *hostnameRoot,int rankRoot);
static int receiveConnectionData(mxmdev_connection_data *connection_data,char *hostnameRoot,int rankRoot);
static int createSocketTCP(char *server,int port,int passive, int *clients);
static inline mxm_error_t mxmdev_send(mxmdev_send_mode_t mode, void *buffer, size_t length, int rankDest, int tag, int context, mxmdev_send_req_t **req);
static inline mxm_error_t mxmdev_recv(mxmdev_recv_mode_t mode, void *buffer, size_t length, int rankSrc,  int tag, int context, mxmdev_recv_req_t **req, mxmdev_mq_status_t *mxm_mq_status);
void mxmdev_wait(mxm_req_base_t *req);
void mxmdev_make_progress();
static void nativeBarrier();
static void Barrier_TCP();


void nativeFinalize()
{
	/* The buffers that are in use belong to the operations that did not complete; only the idle ones are freed */
	fmpj_copy_pool_drain();

	int i;
	mxm_error_t err;
       
	/* Destroy Matched Queue */
        mxm_mq_destroy(mq);

        #ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeFinalize: mxm_mq_destroy() done\n",rank);
        #endif

	/* As occurred with mxm_ep_wireup, mxm_ep_powerdown does not work 
	 * properly (tested MXM 2.0 and MXM 3.0). It works from MXM 3.2 or above */

	/* Disconnect from peers */
	for (i = 0; i < nprocs; ++i)
	{
	        err = mxm_ep_disconnect(mxm_peer_conn_h[i]);

		if (err != MXM_OK)
			fprintf(stderr,"Rank %u->nativeFinalize: Error in mxm_ep_disconnect(): %s\n",rank,mxm_error_string(err));
	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeFinalize: mxm_ep_disconnect() done\n",rank);
        #endif

	/* Destroy MXM endpoint */
	mxm_ep_destroy(mxm_ep);

        #ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeFinalize: mxm_ep_destroy() done\n",rank);
        #endif

 	/* Finalize MXM */
	mxm_cleanup(mxm_context);

        #ifdef DEBUG2
        fprintf(stderr,"Rank %u->nativeFinalize: mxm_cleanup() done\n",rank);
        #endif

        FreeSendRequestList(&mxm_send_reqs);
        FreeRecvRequestList(&mxm_recv_reqs);

	initialized=0;
	free(connection_data);
	free(mxm_peer_conn_h);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeInit
 * Signature: (I[Ljava/lang/String;[IIIIIIJ)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeInit
  (JNIEnv *env, jobject this, jint myRank, jobjectArray processNames, jintArray ranksArr, jint myLocalRank, jint myLocalNRanks, jint port, jlong juuid)
{
	nprocs = (*env)->GetArrayLength(env,ranksArr);
	char **pNames = (char**)calloc(nprocs, sizeof(char*));
  	int i, rankRoot;
  	char *pName, *hostnameRoot;
	int *ranks;
	size_t addrlen;
	unsigned long current_version;
	unsigned long current_major_version;
	unsigned long current_minor_version;
	#if MXM_API < MXM_VERSION(2,0)
	unsigned long long uuid = (unsigned long long) juuid;
	int localNRanks = myLocalNRanks;
	mxm_conn_req_t *conn_reqs = NULL;
	mxm_global_opts_t *mxm_global_opts;
	#endif
	mxm_error_t err;
	mxm_context_opts_t *mxm_context_opts;
	mxm_ep_opts_t *mxm_ep_opts;
	mxmdev_connection_data my_connection_data;

	/* Get my rank */
	my_connection_data.rank = rank = myRank;
	
	/* Get processes names */
	for (i=0; i<nprocs; i++) 
	{
     		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
     		pNames[i] = (char *)(*env)->GetStringUTFChars(env,(jstring)pName,0);
  	}

	/* Get ranks */
	ranks = (*env)->GetIntArrayElements(env, ranksArr, 0);

	/* Check MXM version */
	current_version = mxm_get_version();
	current_major_version = (current_version >> MXM_MAJOR_BIT)& 0xff;
	current_minor_version = (current_version >> MXM_MINOR_BIT) & 0xff;

	#if MXM_API < MXM_VERSION(1,5)
	fprintf(stderr,"Rank %u->nativeInit: mxmdev requires MXM version >= %ld.%ld\n",rank, current_major_version, current_minor_version);
	#endif

	if (current_version != MXM_API)
	{
	        fprintf(stderr,"Rank %u->nativeInit: mxmdev was compiled with MXM version %d.%d but version %ld.%ld detected", rank, MXM_VERNO_MAJOR, MXM_VERNO_MINOR, current_major_version, current_minor_version);
        	exit(-1);
	}

	/* TCP/IP-related stuff */
        if(port <= 1024 || port >= 65536)
                mxm_tcp_port = MXMDEV_TCP_PORT;
        else
                mxm_tcp_port = port;

	rankRoot = ranks[0];
        hostnameRoot = pNames[ranks[0]];

	if(rank == rankRoot)
	{
		if((client_socket = (int *) calloc(nprocs-1,sizeof(int))) == NULL)
        	{
                        perror("nativeInit: Error in calloc");
                        exit(-1);
		}

		if((mxm_tcp_socket=createSocketTCP(NULL,mxm_tcp_port,1,client_socket)) == -1)
                        exit(-1);
	}
	else
	{
	        if((mxm_tcp_socket=createSocketTCP(hostnameRoot,mxm_tcp_port,0,NULL)) == -1)
                        exit(-1);
	}

	#if MXM_API < MXM_VERSION(2,0)

        #ifdef DEBUG2
        if(rank == 0)
	        fprintf(stderr,"Rank %u->nativeInit: uuid 0x%x\n",rank,uuid);
        #endif

	/* Broadcast the unique_uuid to all ranks via TCP/IP */
	if(mxmdev_bcast_uuid(hostnameRoot,rankRoot,&uuid) == -1)
		exit(-1);

	#ifdef DEBUG2
        fprintf(stderr,"Rank %u->nativeInit: mxm_bcast_uuid() done -> 0x%x\n",rank,uuid);
        #endif

	/* Read global options */
	err = mxm_config_read_global_opts(&mxm_global_opts);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_config_read_global_opts(): %s\n",rank,mxm_error_string(err));
		exit(-1);
	}
	#endif

	#if MXM_API < MXM_VERSION(2,1)
	/* Read context options */
	err = mxm_config_read_context_opts(&mxm_context_opts);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_config_read_context_opts(): %s\n",rank,mxm_error_string(err));
		exit(-1);
	}
	#else
	/* Read context and endpoint options */
	err = mxm_config_read_opts(&mxm_context_opts, &mxm_ep_opts, NULL, NULL, 0);
        
	if (err != MXM_OK)
        {
                fprintf(stderr,"Rank %u->nativeInit: Error in mxm_config_read_opts(): %s\n",rank,mxm_error_string(err));
                exit(-1);
        }
	#endif

	#if MXM_API < MXM_VERSION(2,0)
	/* Fix for Java 7 */
	mxm_context_opts->time_accuracy = 0.1;	//MXM_TIME_ACCURACY
	#endif

	/* Initialize MXM and create MXM context */
    	err = mxm_init(mxm_context_opts, &mxm_context);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_init(): %s\n",rank,mxm_error_string(err));
		exit(-1);
	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeInit: mxm_init() done. MXM_VERSION %s\n",rank,MXM_VERNO_STRING);
        #endif

	/**
	* Create a Matched Queue.
	* Matched Queue is a context of sending and receiving messages which maintains
	* ordering between requests. It resembles an MPI communicator.
	*/	
        err = mxm_mq_create(mxm_context, MXMDEV_MQ_CONTEXT, &mq);

        if (err != MXM_OK)
        {
                fprintf(stderr,"Rank %u->nativeInit: Error in mxm_mq_create(): %s\n",rank,mxm_error_string(err));
                exit(-1);
        }

        #ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeInit: mxm_mq_create() done\n",rank);
        #endif

	#if MXM_API < MXM_VERSION(2,1)
	/* Read endpoint options */
	err = mxm_config_read_ep_opts(&mxm_ep_opts);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_config_read_ep_opts(): %s\n",rank,mxm_error_string(err));
		exit(-1);
	}
	#endif

	#if MXM_API < MXM_VERSION(2,0)
	/* Fixes for Java 7 */
	mxm_ep_opts->rdma.timeout.ack = 0.3;		// MXM_ACK_TIMEOUT
	mxm_ep_opts->rdma.timeout.cq_poll = 0.1;	// MXM_POLL_INTERVAL
        mxm_ep_opts->ud.rx.fill_thresh = 0.950;		// MXM_UD_RX_FILL_THRESH

	/* Process placement information */
	mxm_ep_opts->job_id = uuid;			// Unique global job ID
	mxm_ep_opts->local_rank = myLocalRank;		// Local rank
	mxm_ep_opts->num_local_procs = localNRanks;	// Number of local processes
	#endif

	/* Open MXM endpoint */
	err = mxm_ep_create(mxm_context, mxm_ep_opts, &mxm_ep);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_ep_create(): %s\n",rank,mxm_error_string(err));
		exit(-1);
	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeInit: mxm_ep_create() done\n",rank);
        #endif
	
	#if MXM_API < MXM_VERSION(2,0)
	// Get EP address for each PTL
	if (( mxm_context_opts->ptl_bitmap & MXM_BIT(MXM_PTL_SELF)))
		mxmdev_get_ep_addr(&my_connection_data, MXM_PTL_SELF);

	if (( mxm_context_opts->ptl_bitmap & MXM_BIT(MXM_PTL_SHM)))
		mxmdev_get_ep_addr(&my_connection_data, MXM_PTL_SHM);

	if (( mxm_context_opts->ptl_bitmap & MXM_BIT(MXM_PTL_RDMA)))
		mxmdev_get_ep_addr(&my_connection_data, MXM_PTL_RDMA);

	/* Allocate connection requests */
        if((conn_reqs = (mxm_conn_req_t *) calloc(nprocs,sizeof(mxm_conn_req_t))) == NULL)
        {
                perror("nativeInit: Error in calloc");
                exit(-1);
        }
	
        memset(conn_reqs, 0x0, sizeof(mxm_conn_req_t)*nprocs);

	#else
	// Get EP address
	mxmdev_get_ep_addr(&my_connection_data);
	#endif

	/* Allocate resources */
	if((connection_data = (mxmdev_connection_data *) calloc(nprocs,sizeof(mxmdev_connection_data))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		exit(-1);
	}

        if((mxm_peer_conn_h = (mxm_conn_h *) calloc(nprocs,sizeof(mxm_conn_h))) == NULL)
        {
                perror("nativeInit: Error in calloc");
                exit(-1);
        }

        memset(mxm_peer_conn_h, 0x0, sizeof(mxm_conn_h)*nprocs);
	memset(connection_data, 0x0, sizeof(mxmdev_connection_data)*nprocs);

	/* Send my connection data */
	if(sendConnectionData(my_connection_data,connection_data,hostnameRoot,rankRoot) == -1)
		exit(-1);

	#ifdef DEBUG2
	fprintf(stderr,"Rank %u->nativeInit: sendConnectionData() done\n",rank);
	#endif

	if(rank == 0)
	{
		connection_data[0].rank = my_connection_data.rank;

		#if MXM_API < MXM_VERSION(2,0)
		connection_data[0].ptl_addr[MXM_PTL_SELF] = my_connection_data.ptl_addr[MXM_PTL_SELF];
		connection_data[0].ptl_addr[MXM_PTL_RDMA] = my_connection_data.ptl_addr[MXM_PTL_RDMA];
		connection_data[0].ptl_addr[MXM_PTL_SHM]  = my_connection_data.ptl_addr[MXM_PTL_SHM];
		#else
		memcpy(connection_data[0].ep_addr,my_connection_data.ep_addr,sizeof(my_connection_data.ep_addr));
		#endif
	}

	/* Receive the connection data */
	if(receiveConnectionData(connection_data,hostnameRoot,rankRoot) == -1)
		exit(-1);

	#ifdef DEBUG2
	fprintf(stderr,"Rank %u->nativeInit: receiveConnectionData() done\n",rank);
	#endif

	#if MXM_API < MXM_VERSION(2,0)
	for (i = 0; i < nprocs; i++)
	{
		conn_reqs[i].ptl_addr[MXM_PTL_SELF] = (struct sockaddr *) &(connection_data[i].ptl_addr[MXM_PTL_SELF]);
	        conn_reqs[i].ptl_addr[MXM_PTL_RDMA] = (struct sockaddr *) &(connection_data[i].ptl_addr[MXM_PTL_RDMA]);
		conn_reqs[i].ptl_addr[MXM_PTL_SHM]  = (struct sockaddr *) &(connection_data[i].ptl_addr[MXM_PTL_SHM]);	
	}

	/* Connect loop */
    	err = mxm_ep_connect(mxm_ep, conn_reqs, nprocs, MXMDEV_CONNECTION_TIMEOUT);

    	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeInit: Error in mxm_ep_connect(): %s\n", rank,mxm_error_string(err));

		for (i = 0; i < nprocs; i++)
		{
			if(conn_reqs[i].error != MXM_OK)
				fprintf(stderr,"Rank %u->nativeInit: Error connecting to rank %u (%s): %s\n",rank,i,pNames[ranks[i]],mxm_error_string(conn_reqs[i].error));
		}
		exit(-1);
    	}

	/* Saved connection handlers */
	for (i = 0; i < nprocs; ++i)
	 	mxm_peer_conn_h[i] = conn_reqs[i].conn;
	
	#else
	
	/* Connect loop */
	for (i = 0; i < nprocs; i++)
        {
		err = mxm_ep_connect(mxm_ep, (void*)connection_data[i].ep_addr, &mxm_peer_conn_h[i]);

		if(err != MXM_OK)
		{
			fprintf(stderr,"Rank %u->nativeInit: Error connecting to rank %u (%s): %s\n",rank,i,pNames[ranks[i]],mxm_error_string(err));
                	exit(-1);
		}
	
	}

 	/* mxm_ep_wireup is not called: it does not work properly in MXM 2.0 and 3.0 (it works from MXM 3.2 on) */
	#endif

	/* This barrier closes all the open TCP sockets */
	Barrier_TCP();

	#ifdef DEBUG
        fprintf(stderr,"Rank %u->nativeInit: Connect loop done\n",rank);
        #endif

	if(CreateSendRequestList(&mxm_send_reqs,MXMDEV_SEND_REQUEST_LIST) != 0)
		exit(-1);

	if(CreateRecvRequestList(&mxm_recv_reqs,MXMDEV_RECV_REQUEST_LIST) != 0)
		exit(-1);

	#ifdef DEBUG6
	if(rank == 0)
		#if MXM_API < MXM_VERSION(2,0)
		mxm_config_print(stdout, mxm_global_opts, mxm_context_opts, mxm_ep_opts, 1);
		#else
		mxm_config_print(stdout, mxm_context_opts, mxm_ep_opts, MXM_CONFIG_PRINT_FULL);
		#endif
	#endif

	(*env)->ReleaseIntArrayElements(env,ranksArr,ranks,JNI_ABORT);
	for (i=0; i<nprocs; i++) 
	{
		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
		(*env)->ReleaseStringUTFChars(env,(jstring)pName,pNames[i]);
  	}
	free(pNames);

	#if MXM_API < MXM_VERSION(2,0)
	free(conn_reqs);
        mxm_config_free(mxm_global_opts);
	mxm_config_free(mxm_context_opts);
	mxm_config_free(mxm_ep_opts);
	#else
	mxm_config_free_context_opts(mxm_context_opts);
	mxm_config_free_ep_opts(mxm_ep_opts);
	#endif

	#ifdef DEBUG
	if(rank == 0)
	{
        	#ifdef MXMDEV_WAIT_1
		fprintf(stderr,"Rank %u->mxmdev_wait: Using mxm_wait with progress\n",rank);
		#endif

		#ifdef MXMDEV_WAIT_2
		fprintf(stderr,"Rank %u->mxmdev_wait: Using mxm_wait\n",rank);
		#endif

		#ifdef MXMDEV_WAIT_3
		fprintf(stderr,"Rank %u->mxmdev_wait: Using mxm_req_wait\n",rank);
		#endif

		#ifdef MXMDEV_WAIT_4
		fprintf(stderr,"Rank %u->mxmdev_wait: Using mxm_req_test with progress\n",rank);
		#endif

		#ifdef MXMDEV_WAIT_5
		fprintf(stderr,"Rank %u->mxmdev_wait: Using mxm_req_test\n",rank);
		#endif
	}
	#endif

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->nativeInit: init done\n",rank);
	#endif

	initialized=1;
}

/*
 * The array of a non-blocking operation is the program's until the request completes, and the garbage collector may move it in the meantime, but
 * MXM reads or writes the memory that it is given after the call has returned. So a send copies the data when it is posted, and a receive gets a
 * buffer of its own that is copied to the array when the request completes (a global reference keeps the array until then). The request keeps the
 * pointer in its field "pending", and the operation that completes the request takes it from there.
 */
typedef struct
{
	void *data;	/* The data that MXM reads (send) or writes (receive) */
	jarray array;	/* Global reference to the array of a receive, NULL for a send */
	size_t offset;	/* Where the received data goes in the array (bytes) */
	size_t bytes;	/* Size of the buffer */
} mxmdev_pending;

static mxmdev_pending *mxmdev_new_pending(size_t bytes)
{
	mxmdev_pending *pending = malloc(sizeof(mxmdev_pending));

	if(pending != NULL)
	{
		pending->data = fmpj_copy_pool_get(bytes);
		pending->array = NULL;
		pending->offset = 0;
		pending->bytes = bytes;

		if(pending->data == NULL)
		{
			free(pending);
			pending = NULL;
		}
	}

	if(pending == NULL)
	{
		fprintf(stderr,"Rank %d->mxmdev: cannot allocate %lu bytes for a non-blocking operation\n",rank,(unsigned long)bytes);
		nativeFinalize();
		exit(-1);
	}

	return pending;
}

static void mxmdev_set_pending(JNIEnv *env, jobject req, mxmdev_pending *pending)
{
	(*env)->SetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_pending,(jlong)(intptr_t)pending);
}

static mxmdev_pending *mxmdev_take_pending(JNIEnv *env, jobject req)
{
	mxmdev_pending *pending = (mxmdev_pending *)(intptr_t)(*env)->GetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_pending);

	if(pending != NULL)
		mxmdev_set_pending(env,req,NULL);

	return pending;
}

/* The request of a send has completed, so MX does not read the copy any more */
void mxmdev_complete_send(JNIEnv *env, jobject req)
{
	mxmdev_pending *pending = mxmdev_take_pending(env,req);

	if(pending != NULL)
	{
		fmpj_copy_pool_put(pending->data);
		free(pending);
	}
}

/* A receive has completed with the given number of bytes: they go to the array */
void mxmdev_complete_recv(JNIEnv *env, jobject req, size_t received)
{
	mxmdev_pending *pending = mxmdev_take_pending(env,req);

	if(pending == NULL)
		return;

	if(received > pending->bytes)
		received = pending->bytes;

	if(received > 0)
	{
		void *array = (*env)->GetPrimitiveArrayCritical(env,pending->array,0);

		if(array == NULL)
		{
			nativeFinalize();
			exit(-1);
		}

		memcpy(((char*)array)+pending->offset,pending->data,received);
		(*env)->ReleasePrimitiveArrayCritical(env,pending->array,array,0);
	}

	(*env)->DeleteGlobalRef(env,pending->array);
	fmpj_copy_pool_put(pending->data);
	free(pending);
}

static mxmdev_pending *mxmdev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint length)
{
	mxmdev_pending *pending = mxmdev_new_pending(length);
	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	memcpy(pending->data,((char*)buffer)+offset,length);
	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);

	return pending;
}

void nativeSend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	mxm_error_t err;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = mxmdev_send(MXMDEV_BLOCKING_SEND, ((char*)buffer)+offset, length, rankDst, tag, context, NULL);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeSend: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	mxm_error_t err;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = mxmdev_send(MXMDEV_BLOCKING_SSEND, ((char*)buffer)+offset, length, rankDst, tag, context, NULL);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeSsend: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	mxm_error_t err;
	mxmdev_send_req_t *send_req = NULL;

	mxmdev_pending *pending = mxmdev_copy_for_send(env,buf,offset,length);

	err = mxmdev_send(MXMDEV_NONBLOCKING_SEND, pending->data, length, rankDst, tag, context, &send_req);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeIsend: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	mxmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_handle,(jlong)send_req);
}

void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	mxm_error_t err;
	mxmdev_send_req_t *send_req = NULL;

	mxmdev_pending *pending = mxmdev_copy_for_send(env,buf,offset,length);

	err = mxmdev_send(MXMDEV_NONBLOCKING_SSEND, pending->data, length, rankDst, tag, context, &send_req);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeIssend: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	mxmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_handle,(jlong)send_req);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status)
{
	mxm_error_t err;
	mxmdev_recv_req_t *recv_req = NULL;
	mxmdev_mq_status_t mxm_mq_status;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}
	
	err = mxmdev_recv(MXMDEV_BLOCKING_RECV, ((char*)buffer)+offset, length, rankSrc, tag, context, NULL, &mxm_mq_status);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeRecv: Error in mxmdev_recv(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,mxm_mq_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,mxm_mq_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,mxm_mq_status.length);
}

void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	mxm_error_t err;
	mxmdev_recv_req_t *recv_req = NULL;
	mxmdev_mq_status_t mxm_mq_status;

	mxmdev_pending *pending = mxmdev_new_pending(length);

	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;

	if(pending->array == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = mxmdev_recv(MXMDEV_NONBLOCKING_RECV, pending->data, length, rankSrc, tag, context, &recv_req, &mxm_mq_status);

	if (err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeIrecv: Error in mxmdev_recv(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	mxmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_handle,(jlong)recv_req);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
        mxm_error_t err;
        mxmdev_recv_req_t *recv_req = NULL;
        mxmdev_mq_status_t mxm_mq_status;

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

        if(buffer == NULL)
        {
                nativeFinalize();
                exit(-1);
        }

        err = mxmdev_recv(MXMDEV_NONBLOCKING_RECV, buffer, length, rankSrc, tag, context, &recv_req, &mxm_mq_status);

        if (err != MXM_OK)
        {
                fprintf(stderr,"Rank %u->nativeIrecv: Error in mxmdev_recv(): %s\n",rank,mxm_error_string(err));
                nativeFinalize();
                exit(-1);
        }

        (*env)->SetLongField(env,req,FID_xxdev_mxmdev_MXMRequest_handle,(jlong)recv_req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,rankDst,tag,context);
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeProbe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	mxm_error_t err;
	mxm_recv_req_t mxm_recv_req;
	uint32_t mq_tag = MXMDEV_MQ_TAG_NONE;
	uint32_t mq_rtag = MXMDEV_MQ_TAG_NONE;
	int completed = 0;
	int rtag;

	MXMDEV_SET_MQ_TAG(mq_tag, tag, context)

    	mxm_recv_req.base.state		= MXM_REQ_NEW;
	mxm_recv_req.base.mq		= mq;
	mxm_recv_req.base.conn		= (rankSrc == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_SOURCE)? NULL : mxm_peer_conn_h[rankSrc];
	mxm_recv_req.tag		= mq_tag;
	mxm_recv_req.tag_mask		= (tag == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_TAG)? MXMDEV_ANY_TAG_MASK : MXMDEV_TAG_MASK; 

	#ifdef DEBUG3
	fprintf(stderr,"Rank %u->nativeProbe: mxm_req_probe() called with rankSrc %d, rankDest %d, tag %d, context %d, tag_mask <0x%x>, mq_tag <0x%x>\n",rank,rankSrc,rank,tag,context,mxm_recv_req.tag_mask,mq_tag);
	#endif

	do
	{
		err = mxm_req_probe(&mxm_recv_req);

		if (err == MXM_OK)
		{
			completed = 1;
			break;
		}

		if (err == MXM_ERR_NO_MESSAGE)
		{
			mxmdev_make_progress();
			continue;
		}
		else
		{
			fprintf(stderr,"Rank %u->nativeProbe: Error in mxm_req_probe(): %s\n",rank,mxm_error_string(err));
			nativeFinalize();
			exit(-1);
		}
	}while(!completed);

	if(mxm_recv_req.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeProbe: Error in mxm_req_probe(): returned something other than MXM_OK (mxm_recv_req.base.error %d: %s)\n",rank,mxm_recv_req.base.error,mxm_error_string(mxm_recv_req.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	int rlength, rcontext, rsrc;
		
	rsrc 	= mxm_recv_req.completion.sender_imm;
	rlength	= mxm_recv_req.completion.sender_len;
	mq_rtag	= mxm_recv_req.completion.sender_tag;
	MXMDEV_GET_TAG(mq_rtag, rtag)
	MXMDEV_GET_CONTEXT(mq_rtag, rcontext)

	fprintf(stderr,"Rank %u->nativeProbe: mxm_req_probe() done with rankSrc %d, rankDest %d, rlength %d bytes, rtag %d, rcontext %d, tag_mask <0x%x>, mq_rtag <0x%x>\n",rank,rsrc,rank,rlength,rtag,rcontext,mxm_recv_req.tag_mask,mq_rtag);
	#endif

	MXMDEV_GET_TAG(mxm_recv_req.completion.sender_tag, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,mxm_recv_req.completion.sender_imm);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,mxm_recv_req.completion.sender_len);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeIprobe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	mxm_error_t err;
	mxm_recv_req_t mxm_recv_req;
	uint32_t mq_tag = MXMDEV_MQ_TAG_NONE;
	uint32_t mq_rtag = MXMDEV_MQ_TAG_NONE;
	int rtag;

	MXMDEV_SET_MQ_TAG(mq_tag, tag, context)

    	mxm_recv_req.base.state		= MXM_REQ_NEW;
	mxm_recv_req.base.mq		= mq;
	mxm_recv_req.base.conn		= (rankSrc == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_SOURCE)? NULL : mxm_peer_conn_h[rankSrc];
	mxm_recv_req.tag		= mq_tag;
	mxm_recv_req.tag_mask		= (tag == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_TAG)? MXMDEV_ANY_TAG_MASK : MXMDEV_TAG_MASK; 

	err = mxm_req_probe(&mxm_recv_req);

	if (err == MXM_ERR_NO_MESSAGE)
	{
		mxmdev_make_progress();
		return 0;
	}

	if(err != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeIprobe: Error in mxm_req_probe(): %s\n",rank,mxm_error_string(err));
		nativeFinalize();
		exit(-1);
	}

	if(mxm_recv_req.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %u->nativeIprobe: Error in mxm_req_probe(): returned something other than MXM_OK (mxm_recv_req.base.error %d: %s)\n",rank,mxm_recv_req.base.error,mxm_error_string(mxm_recv_req.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	int rlength, rcontext, rsrc;
		
	rsrc 	= mxm_recv_req.completion.sender_imm;
	rlength	= mxm_recv_req.completion.sender_len;
	mq_rtag	= mxm_recv_req.completion.sender_tag;
	MXMDEV_GET_TAG(mq_rtag, rtag)
	MXMDEV_GET_CONTEXT(mq_rtag, rcontext)

	fprintf(stderr,"Rank %u->nativeIprobe: mxm_req_probe() done with rankSrc %d, rankDest %d, rlength %d bytes, rtag %d, rcontext %d, tag_mask <0x%x>, mq_rtag <0x%x>\n",rank,rsrc,rank,rlength,rtag,rcontext,mxm_recv_req.tag_mask,mq_rtag);
	#endif

	MXMDEV_GET_TAG(mxm_recv_req.completion.sender_tag, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,mxm_recv_req.completion.sender_imm);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,mxm_recv_req.completion.sender_len);

	return 1;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	nativeFinalize();
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice
 * Method:    nativeDeviceInit
 * Signature: ()I
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_nativeDeviceInit
  (JNIEnv *env, jclass device)
{
	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_mxmdev_MXMRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/mxmdev/MXMRequest"));
	
	/* Field ID cache */
	FID_xxdev_mxmdev_MXMRequest_handle = (*env)->GetFieldID(env,CL_xxdev_mxmdev_MXMRequest,"handle","J");
	FID_xxdev_mxmdev_MXMRequest_pending = (*env)->GetFieldID(env,CL_xxdev_mxmdev_MXMRequest,"pending","J");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");
}

#if MXM_API < MXM_VERSION(2,0)
static void mxmdev_get_ep_addr(mxmdev_connection_data *conn_data, mxm_ptl_id_t ptl_id)
{
        mxm_error_t err;
        size_t addrlen = sizeof(conn_data->ptl_addr[ptl_id]);

        err = mxm_ep_address(mxm_ep, ptl_id,(struct sockaddr *) &conn_data->ptl_addr[ptl_id], &addrlen);

        if (err != MXM_OK)
        {
                fprintf(stderr,"Rank %u->mxmdev_get_ep_addr: Error in mxm_ep_address(PTL ID %d): %s\n",rank,(int)ptl_id, mxm_error_string(err));
                exit(-1);
        }

        #ifdef DEBUG2
        fprintf(stderr,"Rank %u->mxmdev_get_ep_addr: mxm_ep_address(PTL_ID %d) done\n",rank,ptl_id);
        #endif
}
#else
static void mxmdev_get_ep_addr(mxmdev_connection_data *conn_data)
{
	mxm_error_t err;
	size_t addrlen = MXMDEV_EP_ADDR_LEN;

	err = mxm_ep_get_address(mxm_ep, &(conn_data->ep_addr[0]), &addrlen);

        if (err != MXM_OK)
        {
                fprintf(stderr,"Rank %u->mxmdev_get_ep_addr: Error in mxm_ep_address: %s\n",rank, mxm_error_string(err));
                exit(-1);
        }

        #ifdef DEBUG2
        fprintf(stderr,"Rank %u->mxmdev_get_ep_addr: mxm_ep_address done (addrlen %zu)\n",rank,addrlen);
        #endif
}
#endif


static char *mxmdev_send_mode_string(mxmdev_send_mode_t mode)
{
	switch(mode)
	{
		case MXMDEV_BLOCKING_SEND: 	return "BLOCKING_SEND";
		case MXMDEV_NONBLOCKING_SEND:	return "NONBLOCKING_SEND";
		case MXMDEV_BLOCKING_SSEND:	return "BLOCKING_SSEND";  
		case MXMDEV_NONBLOCKING_SSEND:	return "NONBLOCKING_SSEND";
		default: return "SEND_MODE_UNKNOWN";
	}
	return "SEND_MODE_UNKNOWN";
}

static char *mxmdev_recv_mode_string(mxmdev_recv_mode_t mode)
{
	switch(mode)
	{
		case MXMDEV_BLOCKING_RECV: 	return "BLOCKING_RECV";
		case MXMDEV_NONBLOCKING_RECV:	return "NONBLOCKING_RECV";
		default: return "RECV_MODE_UNKNOWN";
	}
	return "RECV_MODE_UNKNOWN";
}

static inline mxm_error_t mxmdev_send(mxmdev_send_mode_t mode, void *buffer, size_t length, int rankDest, int tag, int context, mxmdev_send_req_t **req)
{
	mxm_error_t err;
	uint32_t mq_tag = MXMDEV_MQ_TAG_NONE;
	mxm_send_req_t local_mxm_send_req;
	mxm_send_req_t *mxm_send_req = NULL;

	switch(mode)
	{
		case MXMDEV_BLOCKING_SEND:
		{
			mxm_send_req = &local_mxm_send_req;
			mxm_send_req->opcode = MXM_REQ_OP_SEND;

			#if MXM_API < MXM_VERSION(2,0)
			mxm_send_req->base.flags = MXM_REQ_FLAG_BLOCKING;
			#else
			mxm_send_req->flags = MXM_REQ_SEND_FLAG_BLOCKING;
			#endif
		}break;
		case MXMDEV_BLOCKING_SSEND:
		{
			mxm_send_req = &local_mxm_send_req;

			#if MXM_API < MXM_VERSION(2,0)
			mxm_send_req->opcode = MXM_REQ_OP_SEND;
			mxm_send_req->base.flags = MXM_REQ_FLAG_BLOCKING | MXM_REQ_FLAG_SEND_SYNC;
			#else
			mxm_send_req->opcode = MXM_REQ_OP_SEND_SYNC;
			mxm_send_req->flags = MXM_REQ_SEND_FLAG_BLOCKING;
			#endif
		}break;
		case MXMDEV_NONBLOCKING_SEND:
		{
			if((*req = GetSendRequestEntry(&mxm_send_reqs)) == NULL)
			{
				nativeFinalize();
				exit(-1);
			}
			mxm_send_req = &((*req)->send_request);
			mxm_send_req->opcode = MXM_REQ_OP_SEND;

			#if MXM_API < MXM_VERSION(2,0)
			mxm_send_req->base.flags = 0;
			#else
			mxm_send_req->flags = 0;
			#endif
		}break;
		case MXMDEV_NONBLOCKING_SSEND:
		{
			if((*req = GetSendRequestEntry(&mxm_send_reqs)) == NULL)
			{
				nativeFinalize();
				exit(-1);
			}
			mxm_send_req = &((*req)->send_request);

			#if MXM_API < MXM_VERSION(2,0)
			mxm_send_req->opcode = MXM_REQ_OP_SEND;
			mxm_send_req->base.flags = MXM_REQ_FLAG_SEND_SYNC;
			#else
			mxm_send_req->opcode = MXM_REQ_OP_SEND_SYNC;
			mxm_send_req->flags = 0;
			#endif
		}break;
		default:
		{
			fprintf(stderr,"Rank %u->mxmdev_send: invalid mxmdev_send_mode_t\n",rank);
			nativeFinalize();
			exit(-1);
		}
	}

	/* prepare send request */			
	MXMDEV_SET_MQ_TAG(mq_tag, tag, context)

	mxm_send_req->base.state		= MXM_REQ_NEW;
	mxm_send_req->base.mq			= mq;
	mxm_send_req->base.conn			= mxm_peer_conn_h[rankDest];
	mxm_send_req->base.data_type		= MXM_REQ_DATA_BUFFER;

	mxm_send_req->base.data.buffer.ptr	= buffer;
	mxm_send_req->base.data.buffer.length	= length;
	mxm_send_req->base.data.buffer.memh   	= MXM_INVALID_MEM_HANDLE;
	mxm_send_req->base.context		= NULL;
	mxm_send_req->base.completed_cb		= NULL;

    	mxm_send_req->op.send.tag		= mq_tag;
    	mxm_send_req->op.send.imm_data		= rank;

	#ifdef DEBUG3
        fprintf(stderr,"Rank %u->mxmdev_send: mxm_req_send(%s) with rankSrc %d, rankDest %d, length %d bytes, tag %d, context %d, mq_tag <0x%x>\n",rank,mxmdev_send_mode_string(mode),rank,rankDest,length,tag,context,mq_tag);
        #endif

	/* post-send */
        err = mxm_req_send(mxm_send_req);

	if (err != MXM_OK)
		return err;
	
	#ifdef DEBUG3
	if(mode == MXMDEV_NONBLOCKING_SSEND || mode == MXMDEV_NONBLOCKING_SEND)
		fprintf(stderr,"Rank %u->mxmdev_send: mxm_req_send() done, req 0x%x\n",rank,*req);
	else
		fprintf(stderr,"Rank %u->mxmdev_send: mxm_req_send() done\n",rank);
	#endif

	if(mode == MXMDEV_BLOCKING_SEND  || mode == MXMDEV_BLOCKING_SSEND)	
	{
		mxmdev_wait(&mxm_send_req->base);

		if(mxm_send_req->base.error != MXM_OK)
		{
			fprintf(stderr,"Rank %u->mxmdev_send: Error in mxmdev_wait(): returned something other than MXM_OK (mxm_send_req->base.error %d: %s)\n",rank,mxm_send_req->base.error,mxm_error_string(mxm_send_req->base.error));
			return mxm_send_req->base.error;
		}

		#ifdef DEBUG3
		fprintf(stderr,"Rank %u->mxmdev_send: mxmdev_wait() done with rankSrc %d, rankDest %d, length %d bytes, tag %d, context %d, mq_tag <0x%x>\n",rank,rank,rankDest,length,tag,context,mq_tag);
		#endif
	}

	return err;
}

static inline mxm_error_t mxmdev_recv(mxmdev_recv_mode_t mode, void *buffer, size_t length, int rankSrc,  int tag, int context, mxmdev_recv_req_t **req, mxmdev_mq_status_t *mxm_mq_status)
{
	mxm_error_t err;
	uint32_t mq_tag = MXMDEV_MQ_TAG_NONE;
	uint32_t mq_rtag = MXMDEV_MQ_TAG_NONE;
	mxm_recv_req_t local_mxm_recv_req;
	mxm_recv_req_t *mxm_recv_req = NULL;

	switch(mode)
	{
		case MXMDEV_BLOCKING_RECV: mxm_recv_req = &local_mxm_recv_req; break;

		case MXMDEV_NONBLOCKING_RECV:
		{
			if((*req = GetRecvRequestEntry(&mxm_recv_reqs)) == NULL)
			{
				nativeFinalize();
				exit(-1);
			}

			mxm_recv_req = &((*req)->recv_request);
		}break;
		default:
		{
			fprintf(stderr,"Rank %u->mxmdev_recv: invalid mxmdev_recv_mode_t\n",rank);
			nativeFinalize();
			exit(-1);
		}
	}

 	/* prepare receive request */
	MXMDEV_SET_MQ_TAG(mq_tag, tag, context)

    	mxm_recv_req->base.state		= MXM_REQ_NEW;
	mxm_recv_req->base.mq			= mq;
	mxm_recv_req->base.conn			= (rankSrc == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_SOURCE)? NULL : mxm_peer_conn_h[rankSrc];
	#if MXM_API < MXM_VERSION(2,0)
	mxm_recv_req->base.flags		= 0;
	#endif
	mxm_recv_req->base.data_type		= MXM_REQ_DATA_BUFFER;

    	mxm_recv_req->base.data.buffer.ptr	= buffer;
    	mxm_recv_req->base.data.buffer.length	= length;
    	mxm_recv_req->base.data.buffer.memh	= MXM_INVALID_MEM_HANDLE;
    	mxm_recv_req->base.context		= NULL;
    	mxm_recv_req->base.completed_cb		= NULL;

	mxm_recv_req->tag			= mq_tag;
	mxm_recv_req->tag_mask			= (tag == es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_TAG)? MXMDEV_ANY_TAG_MASK : MXMDEV_TAG_MASK; 

	#ifdef DEBUG3
        fprintf(stderr,"Rank %u->mxmdev_recv: mxm_req_recv(%s) with rankSrc %d, rankDest %d, length %d bytes, tag %d, context %d, tag_mask <0x%x>, mq_tag <0x%x>\n",rank,mxmdev_recv_mode_string(mode),rankSrc,rank,length,tag,context,mxm_recv_req->tag_mask,mq_tag);
        #endif

	/* post-recv */
        err = mxm_req_recv(mxm_recv_req);

	if (err != MXM_OK)
		return err;

	#ifdef DEBUG3
	if(mode == MXMDEV_NONBLOCKING_RECV)
		fprintf(stderr,"Rank %u->mxmdev_recv: mxm_req_recv() done, req 0x%x\n",rank,*req);
	else
		fprintf(stderr,"Rank %u->mxmdev_recv: mxm_req_recv() done\n",rank);
	#endif

	if(mode == MXMDEV_NONBLOCKING_RECV)
		return err;
	
	if(mode == MXMDEV_BLOCKING_RECV)
	{
		mxmdev_wait(&mxm_recv_req->base);

		if(mxm_recv_req->base.error != MXM_OK)
		{
			fprintf(stderr,"Rank %u->mxmdev_recv: Error in mxmdev_wait(): returned something other than MXM_OK (mxm_recv_req->base.error %d: %s)\n",rank,mxm_recv_req->base.error,mxm_error_string(mxm_recv_req->base.error));
			return mxm_recv_req->base.error;
		}

		#ifdef DEBUG3
		int rlength, rtag, rcontext, rsrc;
		
		rsrc 	= mxm_recv_req->completion.sender_imm;
		rlength	= mxm_recv_req->completion.actual_len;
		mq_rtag	= mxm_recv_req->completion.sender_tag;
		MXMDEV_GET_TAG(mq_rtag, rtag)
		MXMDEV_GET_CONTEXT(mq_rtag, rcontext)

		fprintf(stderr,"Rank %u->mxmdev_recv: mxmdev_wait() done with rankSrc %d, rankDest %d, rlength %d bytes, rtag %d, rcontext %d, mq_rtag <0x%x>\n",rank,rsrc,rank,rlength,rtag,rcontext,mq_rtag);
		#endif

		if(mxm_mq_status != NULL)
		{			
			mxm_mq_status->rankSrc	= mxm_recv_req->completion.sender_imm;
			mxm_mq_status->length	= mxm_recv_req->completion.actual_len;
			mq_rtag	= mxm_recv_req->completion.sender_tag;
			MXMDEV_GET_TAG(mq_rtag, mxm_mq_status->tag)
			MXMDEV_GET_CONTEXT(mq_rtag, mxm_mq_status->context)		
		}
	}

	return err;
}

void mxmdev_wait(mxm_req_base_t *req)
{
	/* Four ways of waiting for request completion */
	
	#ifdef MXMDEV_WAIT_1
	mxm_wait_t wait;
	wait.req = req;
	wait.state = MXM_REQ_COMPLETED;
	wait.progress_cb = mxmdev_make_progress;
	wait.progress_arg = NULL;
	mxm_wait(&wait);
	#endif
	
	#ifdef MXMDEV_WAIT_2
	// This is equivalent to mxm_req_wait
	mxm_wait_t wait;
	wait.req = req;
	wait.state = MXM_REQ_COMPLETED;
	wait.progress_cb = NULL;
	wait.progress_arg = NULL;
	mxm_wait(&wait);
	#endif
	
	#ifdef MXMDEV_WAIT_3
	mxm_req_wait(req);
	#endif
	
	#ifdef MXMDEV_WAIT_4
 	while(!mxm_req_test(req))
		mxmdev_make_progress();
	#endif
	
	#ifdef MXMDEV_WAIT_5
 	//This hangs!!!!! It makes no progress...
	while(1) mxm_req_test(req);
	#endif
}

void mxmdev_make_progress()
{
        mxm_error_t err;

        err = mxm_progress(mxm_context);

        if ((err != MXM_OK) && (err != MXM_ERR_NO_PROGRESS))
        {
                fprintf(stderr,"Rank %u->mxmdev_make_progress: Error in mxm_progress(): %s\n",rank,mxm_error_string(err));
                nativeFinalize();
                exit(-1);
        }
}

static void Barrier_TCP()
{
	int i;
	int ping=rank;

        #ifdef DEBUG4
        fprintf(stderr,"Rank %d->Barrier_TCP init\n",rank);
        #endif

	if(rank == 0)
	{
		/* Receive from the other processes */
		for(i=0;i<nprocs-1;i++)
		{
			/* Recibimos ping */  
			if (recv(client_socket[i],&ping,sizeof(int),MSG_WAITALL)==-1)   
			{   
				perror("Barrier_TCP(): recv master");
				nativeFinalize();
				exit(-1);
			}
			#ifdef DEBUG4
			fprintf(stderr,"Rank %d->Barrier_TCP: receives from rank %u\n",rank,ping);
			#endif
		}

		ping=0;
		for(i=0;i<nprocs-1;i++)
		{	
			/* Send ping to process i */  
			if (send(client_socket[i],&ping,sizeof(int),0) == -1)   
			{		   
				perror("Barrier_TCP(): send master");
				nativeFinalize();
				exit(-1);
			}

			close(client_socket[i]);
			#ifdef DEBUG4
			fprintf(stderr,"Rank %d->Barrier_TCP: sends to rank %u\n",rank,i);
			#endif
		}
		free(client_socket);
	}	
	else
	{
		/* Send ping to process 0 */
		if (send(mxm_tcp_socket,&ping,sizeof(int),0) == -1)   
		{  
			perror ("Barrier_TCP(): send slave");
			nativeFinalize();
			exit(-1);
		}

		#ifdef DEBUG4
  		fprintf(stderr,"Rank %d->Barrier_TCP: sends to rank 0\n",rank);
		#endif
			
		/* Receive ping from process 0 */ 
		if (recv(mxm_tcp_socket,&ping,sizeof(int),MSG_WAITALL) == -1)
		{
			perror ("Barrier_TCP(): recv slave");
			nativeFinalize();
			exit(-1);
		}

		#ifdef DEBUG4
		fprintf(stderr,"Rank %d->Barrier_TCP: receives from rank %u\n",rank,ping);
		#endif
	}

	close(mxm_tcp_socket);
	
        #ifdef DEBUG4
        fprintf(stderr,"Rank %d->Barrier_TCP end\n",rank);
        #endif
}

static void nativeBarrier()
{
	int ping;
	int i;
	mxm_error_t err;

	#ifdef DEBUG4
        fprintf(stderr,"Rank %d->nativeBarrier init\n",rank);
        #endif

	if(rank == 0)
        {
                for(i=1;i<nprocs;i++)
                {
			err = mxmdev_recv(MXMDEV_BLOCKING_RECV, &ping, sizeof(int), i/*es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice_ANY_SOURCE*/, MXMDEV_TAG_BARRIER, MXMDEV_CONTEXT_BARRIER, NULL, NULL);

			if (err != MXM_OK)
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mxmdev_recv(): %s\n",rank,mxm_error_string(err));
				nativeFinalize();
				exit(-1);
			}

			#ifdef DEBUG4
			fprintf(stderr,"Rank %d->nativeBarrier: receives from rank %d\n",rank,ping);
			#endif
                }

	        for(i=1;i<nprocs;i++)
                {
			err = mxmdev_send(MXMDEV_BLOCKING_SEND, &rank, sizeof(int), i, MXMDEV_TAG_BARRIER, MXMDEV_CONTEXT_BARRIER, NULL);

			if (err != MXM_OK)
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
				nativeFinalize();
				exit(-1);
			}

			#ifdef DEBUG4
                        fprintf(stderr,"Rank %d->nativeBarrier: sends to rank %d\n",rank,i);
                        #endif
                }
        }
        else
        {
		err = mxmdev_send(MXMDEV_BLOCKING_SEND, &rank, sizeof(int), 0, MXMDEV_TAG_BARRIER, MXMDEV_CONTEXT_BARRIER, NULL);

		if (err != MXM_OK)
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mxmdev_send(): %s\n",rank,mxm_error_string(err));
			nativeFinalize();
			exit(-1);
		}

                #ifdef DEBUG4
                fprintf(stderr,"Rank %d->nativeBarrier: sends to rank 0\n",rank);
                #endif

		err = mxmdev_recv(MXMDEV_BLOCKING_RECV, &ping, sizeof(int), 0, MXMDEV_TAG_BARRIER, MXMDEV_CONTEXT_BARRIER, NULL, NULL);

		if (err != MXM_OK)
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mxmdev_recv(): %s\n",rank,mxm_error_string(err));
			nativeFinalize();
			exit(-1);
		}
               
	        #ifdef DEBUG4
               	fprintf(stderr,"Rank %d->nativeBarrier: receives from rank %d\n",rank,ping);
                #endif
	}

        #ifdef DEBUG4
        fprintf(stderr,"Rank %d->nativeBarrier end\n",rank);
        #endif
}

static int sendConnectionData(mxmdev_connection_data my_connection_data,mxmdev_connection_data *connection_data,char *hostnameRoot,int rankRoot)
{
	int i;
        mxmdev_connection_data data_temp;
        
        if(rank == rankRoot)
        {
		for(i=0;i<nprocs-1;i++)
		{
			/* Receive the data */
			if (recv(client_socket[i],&data_temp,sizeof(mxmdev_connection_data),MSG_WAITALL) == -1)
			{
				perror("sendConnectionData: recv");
				return -1;
			}

			connection_data[data_temp.rank].rank = data_temp.rank;

			#if MXM_API < MXM_VERSION(2,0)
			connection_data[data_temp.rank].ptl_addr[MXM_PTL_SELF] = data_temp.ptl_addr[MXM_PTL_SELF];
			connection_data[data_temp.rank].ptl_addr[MXM_PTL_RDMA] = data_temp.ptl_addr[MXM_PTL_RDMA];
			connection_data[data_temp.rank].ptl_addr[MXM_PTL_SHM]  = data_temp.ptl_addr[MXM_PTL_SHM];
			#else
			memcpy(connection_data[data_temp.rank].ep_addr, data_temp.ep_addr, sizeof(data_temp.ep_addr));
			#endif

			#ifdef DEBUG5
			fprintf(stderr,"Rank %u->sendConnectionData: Connection data from rank %u\n",rank,connection_data[data_temp.rank].rank);
			#endif
		}
	}
	else
	{
		/* Send its data to the root process */
                if (send(mxm_tcp_socket,&my_connection_data,sizeof(mxmdev_connection_data),0) == -1)
                {
                	perror ("sendConnectionData: send");
                	return -1;
                }

		#ifdef DEBUG5
		fprintf(stderr,"Rank %u->sendConnectionData: Sent connection data to rank %u (%s:%d)\n",rank,rankRoot,hostnameRoot,mxm_tcp_port);
		#endif
	}
	return 0;
}

static int receiveConnectionData(mxmdev_connection_data *connection_data,char *hostnameRoot,int rankRoot)
{
	int i;

	if(rank == rankRoot)
	{
		for(i=0;i<nprocs-1;i++)
		{
			if (send(client_socket[i],connection_data,sizeof(mxmdev_connection_data)*nprocs,0) == -1)
                	{
                		perror ("receiveConnectionData: send");
	                	return -1;
        	        }
		}
	}
	else
	{
		if (recv(mxm_tcp_socket,connection_data,sizeof(mxmdev_connection_data)*nprocs,MSG_WAITALL) == -1)
		{
			perror("receiveConnectionData: recv");
			return -1;
		}

		#ifdef DEBUG5
		fprintf(stderr,"Rank %u->receiveConnectionData: Received connection data\n",rank);
		#endif
	}

	return 0;
}

static int mxmdev_bcast_uuid(char *hostnameRoot, int rankRoot, unsigned long long *uuid)
{
	int i;
	int error;

        if(rank == rankRoot)
        {
		for(i=0;i<nprocs-1;i++)
		{
			/* Send the uuid */
			if (send(client_socket[i],uuid,sizeof(unsigned long long),0) == -1)
			{
				perror("mxmdev_bcast_uuid: send");
				return -1;
			}
		}
	}
	else
	{
		/* Receive the uuid */
		if (recv(mxm_tcp_socket,uuid,sizeof(unsigned long long),MSG_WAITALL) == -1)
                {
                	perror ("mxmdev_bcast_uuid: recv");
                	return -1;
                }
	}

	return 0;
}

static int createSocketTCP(char *server,int port,int passive, int *client_socket)
{
	int sock_fd;
	int sock_temp;
	int c = 1, i = 0;
	struct addrinfo hints, *res = NULL, *p = NULL;
	char service[10];
	int err;
	char ipstr6[INET6_ADDRSTRLEN];
        char ipstr[INET_ADDRSTRLEN];
	void *addr;
	int connected = 0;
	struct sockaddr_in *ipv4;
	struct sockaddr_in6 *ipv6;
	socklen_t address_size=sizeof(struct sockaddr);
        struct sockaddr_storage their_addr;

	snprintf(service,10,"%u",port);
	memset(&hints, 0, sizeof(hints));

	hints.ai_socktype = SOCK_STREAM;
	hints.ai_family = AF_UNSPEC;	// don't care IPv4 or IPv6

	if(passive == 1)
		hints.ai_flags = AI_PASSIVE;     // fill in my IP for me

	if ((err = getaddrinfo(server, service, &hints, &res)) != 0)
	{
        	fprintf(stderr,"Rank %u->createSocketTCP(passive %d): getaddrinfo: Error resolving %s, error code %d (%s)\n", rank,passive,server,err,gai_strerror(err));
           	return -1;
	}

	if(res == NULL)
	{
		fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: getaddrinfo returned NULL linked list\n", rank,passive);
		return -1;
	}

	for(p = res;p != NULL; p = p->ai_next)
	{
		if (p->ai_family == AF_INET)
		{
			ipv4 = (struct sockaddr_in *)p->ai_addr;
	                addr = &(ipv4->sin_addr);
                	inet_ntop(p->ai_family, addr, ipstr, sizeof ipstr);
			#ifdef DEBUG5
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Hostname %s resolved to %s (IPv4)\n", rank,passive,server,ipstr);
			#endif
		}
		else if (p->ai_family == AF_INET6)
		{
			ipv6 = (struct sockaddr_in6 *)p->ai_addr;
			addr = &(ipv6->sin6_addr);
			inet_ntop(p->ai_family, addr, ipstr6, sizeof ipstr6);
			#ifdef DEBUG5
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Hostname %s resolved to %s (IPv6)\n", rank,passive,server,ipstr6);
			#endif
		}
		else 
		{
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: getaddrinfo returned invalid AF_INET type: %d\n", rank,passive,res->ai_family);
			return -1;
		}

        	/* Create a TCP socket */
	        if((sock_fd=socket(p->ai_family, p->ai_socktype, p->ai_protocol)) == -1)
        	{
			#ifdef DEBUG5
                	perror("createSocketTCP(): socket");
			#endif
	                continue;
        	}

		if(setsockopt(sock_fd,SOL_SOCKET,SO_REUSEADDR,&c,sizeof(c)) == -1)
	        {
        	       	perror("createSocketTCP(): setsockopt");
	        	return -1;
		}

		if(passive == 1)
		{
			if (bind(sock_fd,p->ai_addr, p->ai_addrlen) == -1)
        		{
				#ifdef DEBUG5
				perror("createSocketTCP(): bind"); 
				#endif
				close(sock_fd);
				continue;
        		}
			break;
		}
		else
		{
			#ifdef DEBUG5
			if(p->ai_family == AF_INET)
				fprintf(stderr,"Rank %u->createSocketTCP(): Connecting to %s(%s):%s\n", rank,server,ipstr,service);
			if(p->ai_family == AF_INET6)
				fprintf(stderr,"Rank %u->createSocketTCP(): Connecting to %s(%s):%s\n", rank,server,ipstr6,service);
			#endif

			connected = 0;

			while(!connected)
                	{
                        	err = connect(sock_fd,p->ai_addr,p->ai_addrlen);
                        	if(err == -1)
                        	{
                                	if(errno == ECONNREFUSED || errno == ETIMEDOUT)
                                	{
                                        	usleep(MXMDEV_SLEEP_200MS);
                                        	continue;
                                	}
					#ifdef DEBUG5
	                                perror("createSocketTCP(): connect");
        	                        #endif
					close(sock_fd);
					break;
                        	}
				connected = 1;
                	}
			if(connected)
				break;
		}
	}

	if(p == NULL)
        {
		fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: unable to create socket on %s:%s\n", rank,passive,server,service);
		return -1;
        }

	if (passive == 1)
	{
		#ifdef DEBUG5
		if(p->ai_family == AF_INET)
			fprintf(stderr,"Rank %u->createSocketTCP(): Listening on %s(%s):%s\n", rank,server,ipstr,service);
		if(p->ai_family == AF_INET6)
			fprintf(stderr,"Rank %u->createSocketTCP(): Listening on %s(%s):%s\n", rank,server,ipstr6,service);
		#endif

        	if (listen(sock_fd,SOMAXCONN) == -1)
       		{
			close(sock_fd);
                	perror("createSocketTCP(): listen");
                	return -1;
       		}

		/* Accept connections */
		for(i=0;i<nprocs-1;i++)
		{
			if((client_socket[i] = accept(sock_fd,(struct sockaddr *)&their_addr,&address_size)) == -1)
                	{
                		perror("createSocketTCP(): accept");
	                        return -1;
			}
		}
	}
	#ifdef DEBUG5
	else
		fprintf(stderr,"Rank %u->createSocketTCP(): Connected!\n", rank);
	#endif

	freeaddrinfo(res);

	return sock_fd;
}

