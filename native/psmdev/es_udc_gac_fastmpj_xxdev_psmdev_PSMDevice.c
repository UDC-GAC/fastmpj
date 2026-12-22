#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include <strings.h>
#include <string.h>
#include <unistd.h>
#include <errno.h>
#include <sys/socket.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <psm.h>
#include <psm_mq.h>
#include "es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice.h"
#include "xxdev_psmdev_const.h"
#include "fmpj_copy_pool.h"

static JavaVM *jvm;

jclass   CL_xxdev_Status;
jclass	 CL_xxdev_psmdev_PSMRequest;

jfieldID FID_xxdev_psmdev_PSMRequest_handle;
jfieldID FID_xxdev_psmdev_PSMRequest_pending;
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


/* 

 PSM Connection Setup

 psm_error_t psm_ep_connect(psm_ep_t ep, int num_of_epid, const psm_epid_t *array_of_epid,
               const int *array_of_epid_mask, psm_error_t *array_of_errors,
               psm_epaddr_t *array_of_epaddr, int64_t timeout);

 [pre] The user has opened a local endpoint and obtained a list of endpoint
       IDs to connect to a given endpoint handle using an out-of-band
       mechanism not provided by PSM.

 Each endpoint id (or epid) has been obtained through an out-of-band
 mechanism and each endpoint must have been opened with the same uuid key.

 It is assumed that the user can provide an out-of-band mechanism to distribute the endpoint IDs
 in order to establish connections between endpoints (psm_ep_connect for more information).

 Therefore, connection data (epids) is obtained with TCP sockets as well ass the Unique Job UUID

*/

static int sendConnectionData(psm_connection_data my_conn_data,psm_connection_data *conn_data,char *hostnameRoot,int rankRoot);
static int receiveConnectionData(psm_connection_data *conn_data,char *hostnameRoot,int rankRoot);
static int psm_bcast_uuid(char *hostnameRoot, int rankRoot);
static int createSocketTCP(char *server,int port,int passive);

int psm_tcp_socket;
int psm_tcp_port;
int *tempSocket = NULL;
uint32_t ib_unit = 0;	/* InfiniPath unit number to use to open a port */
uint64_t ib_port = 0;	/* IB port to use */

int rank;
int nprocs;
int initialized=0;
psm_ep_t endpoint;				/* My Endpoint */
psm_epid_t endpointID; 				/* My Endpoint ID */
psm_epaddr_t *peer_endpoints_addr = NULL;	/* List of Endpoint Addresses */
psm_epid_t *peer_endpointIDs = NULL;		/* List of Endpoint IDs */
uint64_t *peer_networkIDs = NULL;		/* List of Network IDs */
psm_uuid_t unique_job_uuid;			/* Unique Job UUID */
psm_mq_t mq;					/* PSM Matched Queue component */

void nativeBarrier();

void nativeFinalize()
{
	/* The buffers that are in use belong to the operations that did not complete; only the idle ones are freed */
	fmpj_copy_pool_drain();

        psm_error_t err;
		
	err = psm_mq_finalize(mq);

	 if (err != PSM_OK)
	{
                fprintf(stderr,"Rank %d->nativeFinalize: Error in psm_mq_finalize(): %s\n",rank,psm_error_get_string(err));
                exit(-1);
        }

	#ifdef DEBUG2
        fprintf(stderr,"Rank %d->nativeFinalize: psm_mq_finalize() done\n",rank);
        #endif

 	/* [in] timeout How long to wait in nanoseconds if mode is
 	 *                      PSM_EP_CLOSE_GRACEFUL, 0 waits forever.  If mode is
 	 *                      PSM_EP_CLOSE_FORCE, this parameter is ignored.
 	 */
       	err = psm_ep_close(endpoint, PSM_EP_CLOSE_GRACEFUL, PSMDEV_EP_CLOSE_TIMEOUT);

        if (err != PSM_OK)
	{
                fprintf(stderr,"Rank %d->nativeFinalize: Error in psm_ep_close(): %s\n",rank,psm_error_get_string(err));
                exit(-1);
        }

        #ifdef DEBUG2
        fprintf(stderr,"Rank %d->nativeFinalize: psm_ep_close() done\n",rank);
        #endif

	/* Finalize PSM */
        err = psm_finalize();

        if (err != PSM_OK)
	{
                fprintf(stderr,"Rank %d->nativeFinalize: Error in psm_finalize(): %s\n",rank,psm_error_get_string(err));
                exit(-1);
        }

        #ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeFinalize: psm_finalize() done\n",rank);
        #endif

	free(peer_endpoints_addr);
	free(peer_endpointIDs);
	free(peer_networkIDs);

	initialized=0;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeInit
 * Signature: (I[Ljava/lang/String;[IIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeInit
  (JNIEnv *env, jobject this, jint myRank, jobjectArray processNames, jintArray ranksArr, jint myLocalRank, jint myLocalNRanks, jint port)
{
	nprocs = (*env)->GetArrayLength(env,ranksArr);
	char **pNames = (char**)calloc(nprocs, sizeof(char*));
  	int i,j;
  	char *pName;
	int *ranks;
	int localNRanks;
	char env_string[256];
	int verno_major = PSM_VERNO_MAJOR;
	int verno_minor = PSM_VERNO_MINOR;
	uint32_t num_units = 0;
	psm_error_t err;
	psm_error_t  *errs_out = NULL;
	struct psm_ep_open_opts endpoint_opt;
	psm_connection_data my_conn_data;
	psm_connection_data *conn_data = NULL;
	
	rank = myRank;
	localNRanks = myLocalNRanks;

	/* Get processes names */
	for (i=0; i<nprocs; i++) 
	{
     		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
     		pNames[i] = (char *)(*env)->GetStringUTFChars(env,(jstring)pName,0);
  	}

	/* Get ranks */
	ranks = (*env)->GetIntArrayElements(env, ranksArr, 0);

	if(port < 1024 || port >= 65536)
		psm_tcp_port = PSMDEV_TCP_PORT;
	else
		psm_tcp_port = port;

	/* PSM_ERRHANDLER_NO_HANDLER: Bypasses the default PSM error handler and returns all errors to the user (this is the default) */
	err = psm_error_register_handler(NULL, PSM_ERRHANDLER_NO_HANDLER);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_error_register_handler(): %s\n",rank,psm_error_get_string(err));
		exit(-1);
    	}

	/* Broadcast the unique_job_uuid to all ranks via TCP/IP */
	if(psm_bcast_uuid(pNames[ranks[0]],ranks[0]) == -1)
		exit(-1);

	#ifdef DEBUG2
        fprintf(stderr,"Rank %d->nativeInit: psm_bcast_uuid() done\n",rank);
        #endif

  	/* Init PSM */
        err = psm_init(&verno_major, &verno_minor);

	if (err != PSM_OK)
	{
		if(verno_major > PSM_VERNO_MAJOR)
		{
			fprintf(stderr,"Rank %d->nativeInit: Error in psm_init(): PSM loaded an unexpected/unsupported version (%d.%d)\n", rank, verno_major, verno_minor);
			exit(-1);
		}
		else
		{
	        	fprintf(stderr,"Rank %d->nativeInit: Error in psm_init(): %s\n",rank,psm_error_get_string(err));
			exit(-1);
		}

    	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: psm_init() done. PSM loaded version %d.%d\n", rank, verno_major, verno_minor);
        #endif

	#ifdef DEBUG2
        fprintf(stderr,"Rank %d->nativeInit: rank %d, nprocs %d, localRank %d, localNranks %d\n",rank,rank,nprocs,myLocalRank,localNRanks);
        #endif	

	/* Setup MPI_LOCALRANKID and MPI_LOCALNRANKS so PSM can allocate hardware contexts correctly */
	snprintf(env_string, sizeof(env_string), "%d", myLocalRank);
	setenv("MPI_LOCALRANKID", env_string, 0);
	snprintf(env_string, sizeof(env_string), "%d", localNRanks);
	setenv("MPI_LOCALNRANKS", env_string, 0);

	if(PSM_VERNO >= 0x0105)
	{
		if (getenv("PSM_DEVICES") == NULL)
		{
			char devices[256];
			if (nprocs > localNRanks && localNRanks > 1)
			{
	                	/* There are both local and remote ranks present;
	                 	* we require both the shm and ipath devices in
	                 	* this case. */
				strcpy(devices,"PSM_DEVICES=self,shm,ipath");
			}
			else if (nprocs > localNRanks && localNRanks == 1)
			{
				/* There are only remote ranks; we do not require
				* the shm device. */
				strcpy(devices,"PSM_DEVICES=self,ipath");
			}
			else if (nprocs == localNRanks && localNRanks > 1)
			{
				/* There are only local ranks; we do not require the
				* ipath device. */
				strcpy(devices,"PSM_DEVICES=self,shm");
			}
			else if (nprocs == 1 && localNRanks == 1)
			{
				/* This is the only rank; we do not need either the
				shm or the ipath device. */
				strcpy(devices,"PSM_DEVICES=self");
			}
			else
			{
				/* Impossible situation? Leave PSM_DEVICES as it
				* previously was. */
			}
			
			if(putenv(devices) != 0)
			{
				perror("nativeInit: Error in putenv");
                		nativeFinalize();
				exit(-1);
			}

			#ifdef DEBUG2
		        fprintf(stderr,"Rank %d->nativeInit: %s\n",rank,devices);
	        	#endif	
		}
	}	

	/* Get number of IB UNITS */
	err = psm_ep_num_devunits(&num_units);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_ep_num_devunits(): %s\n",rank,psm_error_get_string(err));
		exit(-1);
    	}

	#ifdef DEBUG2
        fprintf(stderr,"Rank %d->nativeInit: Using IB unit number %d (%d IB units were detected)\n",rank,ib_unit,num_units);
        #endif

	/* Setup the default endpoint options */
	bzero((void*) &endpoint_opt, sizeof(endpoint_opt));
	err = psm_ep_open_opts_get_defaults(&endpoint_opt);    	
    	endpoint_opt.timeout = PSMDEV_CONNECTION_TIMEOUT*2;
    	endpoint_opt.unit = ib_unit;
	endpoint_opt.affinity = PSM_EP_OPEN_AFFINITY_SKIP; /* do not let PSM set affinity */
    	endpoint_opt.shm_mbytes = -1; /* Choose PSM defaults */
    	endpoint_opt.sendbufs_num = -1; /* Choose PSM defaults */

	#if PSM_VERNO >= 0x0101   
    	endpoint_opt.network_pkey = PSM_EP_OPEN_PKEY_DEFAULT;
	#endif
    
	#if PSM_VERNO >= 0x0107
    	endpoint_opt.port = ib_port;
	#endif

    	/* Open PSM endpoint */
    	err = psm_ep_open(unique_job_uuid, &endpoint_opt, &endpoint, &endpointID);
	
	if (err != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeInit: PSM was unable to open an endpoint. Please make sure that the network link is active on the node\n",rank);
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_ep_open(): %s\n",rank,psm_error_get_string(err));
		psm_finalize();
		exit(-1);
    	}

	err = psm_error_register_handler(endpoint, PSM_ERRHANDLER_NO_HANDLER);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_error_register_handler(): %s\n",rank,psm_error_get_string(err));
		exit(-1);
    	}

	/* Get Endpoint identifier's InfiniPath context number */
	uint64_t cn = psm_epid_context(endpointID);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_epid_context(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
    	}

	/* Get Endpoint identifier's Unique Network ID */
	uint64_t networkID = psm_epid_nid(endpointID);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_epid_nid(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
    	}

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeInit: psm_ep_open() done with endpointID %ld, context number %ld, networkID %ld\n",rank,endpointID,cn,networkID);
	#endif

	/* Fill my connection data */
	my_conn_data.rank = rank;
	my_conn_data.peer_endpointID = endpointID;
	my_conn_data.peer_networkID = networkID;

	if((conn_data=(psm_connection_data*)calloc(nprocs,sizeof(psm_connection_data))) == NULL)
        {
                perror("nativeInit: Error in calloc");
                nativeFinalize();
		exit(-1);
	}

	/* Send my connection data */
	if(sendConnectionData(my_conn_data,conn_data,pNames[ranks[0]],ranks[0]) == -1)
	{
		nativeFinalize();
		exit(-1);
	}

	/* Initialize the MQ component for MQ communication */
	err = psm_mq_init(endpoint, PSM_MQ_ORDERMASK_ALL, NULL, 0, &mq);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_mq_init(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
    	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeInit: psm_mq_init() done\n",rank);
	#endif

	/* Allocate resources */
	if((peer_endpointIDs = (psm_epid_t *) calloc(nprocs,sizeof(psm_epid_t))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		nativeFinalize();
		exit(-1);
	}

	if((peer_networkIDs = (uint64_t *) calloc(nprocs,sizeof(uint64_t))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		nativeFinalize();
		exit(-1);
	}

	if((peer_endpoints_addr = (psm_epaddr_t *) calloc(nprocs,sizeof(psm_epaddr_t))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		nativeFinalize();
		exit(-1);
	}

	if((errs_out = (psm_error_t *) calloc(nprocs,sizeof(psm_error_t))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		nativeFinalize();
		exit(-1);
	}

	if(rank == 0)
	{
		conn_data[0].peer_endpointID = my_conn_data.peer_endpointID;
		conn_data[0].peer_networkID = my_conn_data.peer_networkID;
	}

	/* Receive the connection data */
	if(receiveConnectionData(conn_data,pNames[ranks[0]],ranks[0]) == -1)
	{
		nativeFinalize();
		exit(-1);
	}

	for (i = 0; i < nprocs; i++)
	{
		peer_endpointIDs[i] = conn_data[i].peer_endpointID;
		peer_networkIDs[i] = conn_data[i].peer_networkID;
		#ifdef DEBUG
		fprintf(stderr,"Rank %d->nativeInit: Data connection for Rank %d (%s): endpointID %ld, networkID %ld\n",rank,ranks[i],pNames[i],peer_endpointIDs[i],peer_networkIDs[i]);
		#endif
	}

	/* Provide mappings for network id to hostname:

		hostnames: User-provided array of hostnames (array of NUL-terminated strings) 
		where each hostname index maps to the provided nid hostname.
	*/
	err = psm_map_nid_hostname(nprocs, peer_networkIDs, (const char **)pNames);

	if (err != PSM_OK)
	{
	        fprintf(stderr,"Rank %d->nativeInit: Error in psm_map_nid_hostname(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
    	}

	/* Connect loop */
	err = psm_ep_connect(endpoint, nprocs, peer_endpointIDs, NULL, errs_out, peer_endpoints_addr, PSMDEV_CONNECTION_TIMEOUT*nprocs);

	if (err != PSM_OK)
	{
		for (i = 0; i < nprocs; i++)
		{
			if(errs_out[i] != PSM_OK)
			{
				char *errstr = (char *) psm_error_get_string(errs_out[i]);
				fprintf(stderr,"Rank %d->nativeInit: Error in psm_ep_connect(): %s\n", rank, errstr ? errstr : "unknown connect error");
			}
		}
		nativeFinalize();
		exit(-1);
    	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: Connect loop done\n",rank);
        #endif

	(*env)->ReleaseIntArrayElements(env,ranksArr,ranks,JNI_ABORT);
	for (i=0; i<nprocs; i++) 
	{
		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
		(*env)->ReleaseStringUTFChars(env,(jstring)pName,pNames[i]);
  	}
	free(pNames);
	free(errs_out);
	free(conn_data);

	nativeBarrier();

	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: init done\n",rank);
        #endif

	initialized=1;
}

/*
 * The array of a non-blocking operation is the program's until the request completes, and the garbage collector may move it in the meantime, but
 * PSM reads or writes the memory that it is given after the call has returned. So a send copies the data when it is posted, and a receive gets a
 * buffer of its own that is copied to the array when the request completes (a global reference keeps the array until then). The request keeps the
 * pointer in its field "pending", and the operation that completes the request takes it from there.
 */
typedef struct
{
	void *data;	/* The data that PSM reads (send) or writes (receive) */
	jarray array;	/* Global reference to the array of a receive, NULL for a send */
	size_t offset;	/* Where the received data goes in the array (bytes) */
	size_t bytes;	/* Size of the buffer */
} psmdev_pending;

static psmdev_pending *psmdev_new_pending(size_t bytes)
{
	psmdev_pending *pending = malloc(sizeof(psmdev_pending));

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
		fprintf(stderr,"Rank %d->psmdev: cannot allocate %lu bytes for a non-blocking operation\n",rank,(unsigned long)bytes);
		nativeFinalize();
		exit(-1);
	}

	return pending;
}

static void psmdev_set_pending(JNIEnv *env, jobject req, psmdev_pending *pending)
{
	(*env)->SetLongField(env,req,FID_xxdev_psmdev_PSMRequest_pending,(jlong)(intptr_t)pending);
}

static psmdev_pending *psmdev_take_pending(JNIEnv *env, jobject req)
{
	psmdev_pending *pending = (psmdev_pending *)(intptr_t)(*env)->GetLongField(env,req,FID_xxdev_psmdev_PSMRequest_pending);

	if(pending != NULL)
		psmdev_set_pending(env,req,NULL);

	return pending;
}

/* The request of a send has completed, so PSM does not read the copy any more */
void psmdev_complete_send(JNIEnv *env, jobject req)
{
	psmdev_pending *pending = psmdev_take_pending(env,req);

	if(pending != NULL)
	{
		fmpj_copy_pool_put(pending->data);
		free(pending);
	}
}

/* A receive has completed with the given number of bytes: they go to the array */
void psmdev_complete_recv(JNIEnv *env, jobject req, size_t received)
{
	psmdev_pending *pending = psmdev_take_pending(env,req);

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

static psmdev_pending *psmdev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint length)
{
	psmdev_pending *pending = psmdev_new_pending(length);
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
	uint64_t mq_stag;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;

	PSMDEV_SET_MQ_TAG(mq_stag, context, tag, rank);

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);
	
	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = psm_mq_send(mq, peer_endpoints_addr[rankDst], flags, mq_stag, ((char*)buffer)+offset, length);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeSend: Error in psm_mq_send(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeSend: psm_mq_send() done with rankDst %d tag %d context %d length %d bytes (mq_stag <0x%x>)\n",rank,rankDst,tag,context,length,mq_stag);
	#endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	uint64_t mq_stag;
    	uint32_t flags = PSM_MQ_FLAG_SENDSYNC;
	psm_error_t err;

	PSMDEV_SET_MQ_TAG(mq_stag, context, tag, rank);

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = psm_mq_send(mq, peer_endpoints_addr[rankDst], flags, mq_stag, ((char*)buffer)+offset, length);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeSsend: Error in psm_mq_send(PSM_MQ_FLAG_SENDSYNC): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeSsend: psm_mq_send(PSM_MQ_FLAG_SENDSYNC) done with rankDst %d tag %d context %d length %d bytes (mq_stag <0x%x>)\n",rank,rankDst,tag,context,length,mq_stag);
	#endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	uint64_t mq_stag;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;
	psm_mq_req_t psm_request;

	PSMDEV_SET_MQ_TAG(mq_stag, context, tag, rank);

	psmdev_pending *pending = psmdev_copy_for_send(env,buf,offset,length);

	err = psm_mq_isend(mq, peer_endpoints_addr[rankDst], flags, mq_stag, pending->data, length, NULL, &psm_request);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeIsend: Error in psm_mq_isend(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIsend: psm_mq_isend() done with rankDst %d tag %d context %d length %d bytes (mq_stag <0x%x>)\n",rank,rankDst,tag,context,length,mq_stag);
	#endif

	psmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_psmdev_PSMRequest_handle,(jlong)psm_request);
}

void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	uint64_t mq_stag;
    	uint32_t flags = PSM_MQ_FLAG_SENDSYNC;
	psm_error_t err;
	psm_mq_req_t psm_request;

	PSMDEV_SET_MQ_TAG(mq_stag, context, tag, rank);

	psmdev_pending *pending = psmdev_copy_for_send(env,buf,offset,length);

	err = psm_mq_isend(mq, peer_endpoints_addr[rankDst], flags, mq_stag, pending->data, length, NULL, &psm_request);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeIssend: Error in psm_mq_isend(PSM_MQ_FLAG_SENDSYNC): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIssend: psm_mq_isend(PSM_MQ_FLAG_SENDSYNC) done with rankDst %d tag %d context %d length %d bytes (mq_stag <0x%x>)\n",rank,rankDst,tag,context,length,mq_stag);
	#endif

	psmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_psmdev_PSMRequest_handle,(jlong)psm_request);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status)
{
	uint64_t mq_rtag, mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request;

	PSMDEV_SET_MQ_TAG(mq_rtag, context, tag, rankSrc)

	if(rankSrc == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_SOURCE)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

	if(tag == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_TAG)
		mq_rtag_sel = mq_rtag_sel & PSMDEV_MQ_TAGSEL_ANY_TAG;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}
       
	err = psm_mq_irecv(mq, mq_rtag, mq_rtag_sel, flags, ((char*)buffer)+offset, length, NULL, &psm_request);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeRecv: Error in psm_mq_irecv(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeRecv: psm_mq_irecv() done with rankSrc %d tag %d context %d length %d bytes (mq_rtag <0x%x>)\n",rank,rankSrc,tag,context,length,mq_rtag);
	#endif
	
	err = psm_mq_wait(&psm_request, &psm_status);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeRecv: Error in psm_mq_wait(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeRecv: Error in psm_mq_wait(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);

	PSMDEV_GET_TAG(psm_status.msg_tag,tag)
	PSMDEV_GET_SRC_RANK(psm_status.msg_tag,rankSrc)

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeRecv: psm_mq_wait() done with rankSrc %d tag %d context %d nbytes %d (mq_rtag <0x%x>)\n",rank,rankSrc,tag,context,psm_status.nbytes,mq_rtag);
	#endif
	
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,psm_status.nbytes);
}

void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	uint64_t mq_rtag, mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;
	psm_mq_req_t psm_request;

	PSMDEV_SET_MQ_TAG(mq_rtag, context, tag, rankSrc)

    	if(rankSrc == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_SOURCE)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

	if(tag == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_TAG)
		mq_rtag_sel = mq_rtag_sel & PSMDEV_MQ_TAGSEL_ANY_TAG;

	psmdev_pending *pending = psmdev_new_pending(length);

	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;

	if(pending->array == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	err = psm_mq_irecv(mq, mq_rtag, mq_rtag_sel, flags, pending->data, length, NULL, &psm_request);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeIrecv: Error in psm_mq_irecv(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIrecv: psm_mq_irecv() done with rankSrc %d tag %d context %d length %d bytes (mq_rtag <0x%x>)\n",rank,rankSrc,tag,context,length,mq_rtag);
	#endif

	psmdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_psmdev_PSMRequest_handle,(jlong)psm_request);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	uint64_t mq_rtag, mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;
	psm_mq_req_t psm_request;

	PSMDEV_SET_MQ_TAG(mq_rtag, context, tag, rankSrc)

    	if(rankSrc == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_SOURCE)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

	if(tag == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_TAG)
		mq_rtag_sel = mq_rtag_sel & PSMDEV_MQ_TAGSEL_ANY_TAG;

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}
	       	
	err = psm_mq_irecv(mq, mq_rtag, mq_rtag_sel, flags, buffer, length, NULL, &psm_request);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeIrecv: Error in psm_mq_irecv(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIrecv: psm_mq_irecv() done with rankSrc %d tag %d context %d length %d bytes (mq_rtag <0x%x>)\n",rank,rankSrc,tag,context,length,mq_rtag);
	#endif

	(*env)->SetLongField(env,req,FID_xxdev_psmdev_PSMRequest_handle,(jlong)psm_request);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,rankDst,tag,context);
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeProbe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	uint64_t mq_rtag, mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;
	psm_error_t err;
	psm_mq_status_t psm_status;
	int completed = 0;

	PSMDEV_SET_MQ_TAG(mq_rtag, context, tag, rankSrc)

    	if(rankSrc == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_SOURCE)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

	if(tag == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_TAG)
		mq_rtag_sel = mq_rtag_sel & PSMDEV_MQ_TAGSEL_ANY_TAG;

	do
	{
		err = psm_mq_iprobe(mq, mq_rtag, mq_rtag_sel, &psm_status);

    		if(err == PSM_OK)
			completed = 1;
	
	}while(!completed);

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeProbe: Error in psm_mq_iprobe(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	PSMDEV_GET_TAG(psm_status.msg_tag,tag)
	PSMDEV_GET_SRC_RANK(psm_status.msg_tag,rankSrc)

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeProbe: psm_mq_iprobe() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,psm_status.nbytes);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,psm_status.nbytes);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeIprobe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	uint64_t mq_rtag, mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;
	psm_error_t err;
	psm_mq_status_t psm_status;
	
	PSMDEV_SET_MQ_TAG(mq_rtag, context, tag, rankSrc)

    	if(rankSrc == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_SOURCE)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

	if(tag == es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_ANY_TAG)
		mq_rtag_sel = mq_rtag_sel & PSMDEV_MQ_TAGSEL_ANY_TAG;

	err = psm_mq_iprobe(mq, mq_rtag, mq_rtag_sel, &psm_status);

    	if(err != PSM_OK)
		return 0;

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeIprobe: Error in psm_mq_iprobe(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	PSMDEV_GET_TAG(psm_status.msg_tag,tag)
	PSMDEV_GET_SRC_RANK(psm_status.msg_tag,rankSrc)

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIprobe: psm_mq_iprobe() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,psm_status.nbytes);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,psm_status.nbytes);

	return 1;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	nativeFinalize();
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice
 * Method:    nativeDeviceInit
 * Signature: ()I
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice_nativeDeviceInit
  (JNIEnv *env, jclass device)
{
	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_psmdev_PSMRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/psmdev/PSMRequest"));
	
	/* Field ID cache */
	FID_xxdev_psmdev_PSMRequest_handle = (*env)->GetFieldID(env,CL_xxdev_psmdev_PSMRequest,"handle","J");
	FID_xxdev_psmdev_PSMRequest_pending = (*env)->GetFieldID(env,CL_xxdev_psmdev_PSMRequest,"pending","J");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");
}

void nativeBarrier()
{
	uint64_t mq_stag;
	uint64_t mq_rtag;
	uint64_t mq_rtag_sel;
    	uint32_t flags = PSMDEV_MQ_FLAGS_NONE;
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request;
	int i;
	int ping;

  	#ifdef DEBUG4
        fprintf(stderr,"Rank %d->nativeBarrier init\n",rank);
        #endif

	if(rank == 0)
        {
                for(i=1;i<nprocs;i++)
                {		
			PSMDEV_SET_MQ_TAG(mq_rtag, PSMDEV_CONTEXT_BARRIER, PSMDEV_TAG_BARRIER, i)
			mq_rtag_sel = PSMDEV_MQ_TAGSEL_ANY_SRC_RANK;

			err = psm_mq_irecv(mq, mq_rtag, mq_rtag_sel, flags, &ping, sizeof(int), NULL, &psm_request);

			if(err != PSM_OK) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_irecv(): %s\n",rank,psm_error_get_string(err));
				nativeFinalize();
				exit(-1);
			}

			err = psm_mq_wait(&psm_request, &psm_status);

			if(err != PSM_OK) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_wait(): %s\n",rank,psm_error_get_string(err));
				nativeFinalize();
				exit(-1);
			}

			if(psm_status.error_code != PSM_OK)
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_wait(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
				nativeFinalize();
				exit(-1);
			}

	               #ifdef DEBUG4
                       fprintf(stderr,"Rank %d->nativeBarrier: receives from rank %d\n",rank,ping);
                       #endif
                }

	        for(i=1;i<nprocs;i++)
                {
			PSMDEV_SET_MQ_TAG(mq_stag, PSMDEV_CONTEXT_BARRIER, PSMDEV_TAG_BARRIER, rank);

			err = psm_mq_send(mq, peer_endpoints_addr[i], flags, mq_stag, &rank, sizeof(int));

			if(err != PSM_OK) 
			{
				fprintf(stderr,"Rank %d->nativeSend: Error in psm_mq_send(): %s\n",rank,psm_error_get_string(err));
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
		PSMDEV_SET_MQ_TAG(mq_stag, PSMDEV_CONTEXT_BARRIER, PSMDEV_TAG_BARRIER, rank);

		err = psm_mq_send(mq, peer_endpoints_addr[0], flags, mq_stag, &rank, sizeof(int));

		if(err != PSM_OK) 
		{
			fprintf(stderr,"Rank %d->nativeSend: Error in psm_mq_send(): %s\n",rank,psm_error_get_string(err));
			nativeFinalize();
			exit(-1);
		}
	
                #ifdef DEBUG4
                fprintf(stderr,"Rank %d->nativeBarrier: sends to rank 0\n",rank);
                #endif
            
                PSMDEV_SET_MQ_TAG(mq_rtag, PSMDEV_CONTEXT_BARRIER, PSMDEV_TAG_BARRIER, 0)
		mq_rtag_sel = PSMDEV_MQ_TAGSEL_ALL;

		err = psm_mq_irecv(mq, mq_rtag, mq_rtag_sel, flags, &ping, sizeof(int), NULL, &psm_request);

		if(err != PSM_OK) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_irecv(): %s\n",rank,psm_error_get_string(err));
			nativeFinalize();
			exit(-1);
		}

		err = psm_mq_wait(&psm_request, &psm_status);

		if(err != PSM_OK) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_wait(): %s\n",rank,psm_error_get_string(err));
			nativeFinalize();
			exit(-1);
		}

		if(psm_status.error_code != PSM_OK)
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in psm_mq_wait(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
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

static int sendConnectionData(psm_connection_data my_conn_data,psm_connection_data *conn_data,char *hostnameRoot,int rankRoot)
{
	int i;
        psm_connection_data data_temp;
        
        if(rank == rankRoot)
        {
                for(i=0;i<nprocs-1;i++)
		{
			/* Receive the data */
			if (recv(tempSocket[i],&data_temp,sizeof(psm_connection_data),MSG_WAITALL) == -1)
			{
				perror("sendConnectionData: recv");
				return -1;
			}
			conn_data[data_temp.rank].rank = data_temp.rank;
			conn_data[data_temp.rank].peer_endpointID = data_temp.peer_endpointID;
			conn_data[data_temp.rank].peer_networkID = data_temp.peer_networkID;
			
			#ifdef DEBUG5
			fprintf(stderr,"Rank %d->sendConnectionData: Connection from rank %d: endpointID %ld, networkID %ld\n",rank,conn_data[data_temp.rank].rank,conn_data[data_temp.rank].peer_endpointID,conn_data[data_temp.rank].peer_networkID);
			#endif
		}
	}
	else
	{
		/* Send its data to process 0 */
                if (send(psm_tcp_socket,&my_conn_data,sizeof(psm_connection_data),0) == -1)
                {
                	perror ("sendConnectionData: send");
                	return -1;
                }
		#ifdef DEBUG5
		fprintf(stderr,"Rank %d->sendConnectionData: Sent data to rank %d (%s:%d)\n",rank,rankRoot,hostnameRoot,psm_tcp_port);
		#endif
	}
	return 0;
}

static int receiveConnectionData(psm_connection_data *conn_data,char *hostnameRoot,int rankRoot)
{
	int i;

	if(rank == rankRoot)
	{
		for(i=0;i<nprocs-1;i++)
		{
			if (send(tempSocket[i],conn_data,sizeof(psm_connection_data)*nprocs,0) == -1)
                	{
                		perror ("receiveConnectionData: send");
	                	return -1;
        	        }
			close(tempSocket[i]);
		}
		free(tempSocket);
	}
	else
	{
		if (recv(psm_tcp_socket,conn_data,sizeof(psm_connection_data)*nprocs,MSG_WAITALL) == -1)
		{
			perror("receiveConnectionData: recv");
			return -1;
		}

		#ifdef DEBUG5
		fprintf(stderr,"Rank %d->receiveConnectionData: Received connection data from rank %d\n",rank,rankRoot);
		#endif
	}

	close(psm_tcp_socket);
	return 0;
}

static int psm_bcast_uuid(char *hostnameRoot, int rankRoot)
{
	unsigned long long *uu = (unsigned long long *) unique_job_uuid;
	int i;
	int error;
	socklen_t address_size=sizeof(struct sockaddr_storage);
	struct sockaddr_storage their_addr;

	/* Only the root generates a unique job id */
	if(rank == rankRoot)
		psm_uuid_generate(unique_job_uuid);

        if(rank == rankRoot)
        {
		if((tempSocket = (int *) calloc(nprocs-1,sizeof(int))) == NULL)
		{
			perror("psm_bcast_uuid: Error in calloc");
			return -1;
		}

		if((psm_tcp_socket=createSocketTCP(NULL,psm_tcp_port,1)) == -1)
	       	        return -1;
		
		for(i=0;i<nprocs-1;i++)
		{
			if((tempSocket[i] = accept(psm_tcp_socket,(struct sockaddr *)&their_addr,&address_size)) == -1)
			{
				perror("psm_bcast_uuid: accept");
				return -1;
			}

			/* Send the uuid */
			if (send(tempSocket[i],&unique_job_uuid,sizeof(psm_uuid_t),0) == -1)
			{
				perror("psm_bcast_uuid: send");
				return -1;
			}
		}
	}
	else
	{
		#ifdef DEBUG5
		fprintf(stderr,"Rank %d->psm_bcast_uuid: Connecting to rank %d (%s:%d)\n",rank,rankRoot,hostnameRoot,psm_tcp_port);
		#endif

		if((psm_tcp_socket=createSocketTCP(hostnameRoot,psm_tcp_port,0)) == -1)
                        return -1;

		/* Receive the uuid */
		if (recv(psm_tcp_socket,&unique_job_uuid,sizeof(psm_uuid_t),MSG_WAITALL) == -1)
                {
                	perror ("psm_bcast_uuid: recv");
                	return -1;
                }
	}

	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->psm_bcast_uuid: unique_job_uuid %llu-%llu\n",rank,uu[0],uu[1]);
	#endif

	return 0;
}

static int createSocketTCP(char *server,int port,int passive)
{
	int sock_fd;
	int c = 1;
	struct addrinfo hints, *res = NULL, *p = NULL;
	char service[10];
	int err;
	char ipstr6[INET6_ADDRSTRLEN];
        char ipstr[INET_ADDRSTRLEN];
	void *addr;
	int connected = 0;
	struct sockaddr_in *ipv4;
	struct sockaddr_in6 *ipv6;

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
                                        	usleep(PSMDEV_SLEEP_200MS);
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
	}

	freeaddrinfo(res);

	#ifdef DEBUG5
	fprintf(stderr,"Rank %u->createSocketTCP(): ended\n", rank);
	#endif

	return sock_fd;
}

