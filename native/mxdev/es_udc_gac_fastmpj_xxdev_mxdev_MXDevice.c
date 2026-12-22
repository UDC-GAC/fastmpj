#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <jni.h>
#include "myriexpress.h"
#include "es_udc_gac_fastmpj_xxdev_mxdev_MXDevice.h"
#include "xxdev_mxdev_const.h"
#include "fmpj_copy_pool.h"

static JavaVM *jvm;

jclass   CL_xxdev_Status;
jclass	 CL_xxdev_mxdev_MXRequest;

jfieldID FID_xxdev_mxdev_MXRequest_handle;
jfieldID FID_xxdev_mxdev_MXRequest_pending;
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
uint32_t filter = 0xcafebabe;
mx_endpoint_t endpoint;
mx_endpoint_addr_t *peer_endpoints_addr = NULL;


uint64_t getTime()
{
        uint64_t tstamp;
        struct timeval tv;

        if (gettimeofday(&tv, NULL))
        {
                perror("gettimeofday");
                exit(-1);
        }
        tstamp = (((uint64_t)tv.tv_sec) * 1000) + (tv.tv_usec / 1000);
 
 	/* In milliseconds */
        return tstamp;
}

void nativeBarrier();

void nativeFinalize()
{
	/* The buffers that are in use belong to the operations that did not complete; only the idle ones are freed */
	fmpj_copy_pool_drain();

        mx_return_t rc;
	int i;

        /* Close the endpoint */
        rc = mx_close_endpoint(endpoint);

        if(rc != MX_SUCCESS)
        {
                fprintf(stderr,"Rank %d->nativeFinalize: Error in mx_close_endpoint(): %s\n",rank,mx_strerror(rc));
                exit(-1);
        }

        #ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeFinalize: mx_close_endpoint() done\n",rank);
        #endif

        free(peer_endpoints_addr);

        /* Finish OpenMX */
        rc = mx_finalize();

        if(rc != MX_SUCCESS)
        {
                fprintf(stderr,"Rank %d->nativeFinalize: Error in mx_finalize(): %s\n",rank,mx_strerror(rc));
                exit(-1);
        }

        #ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeFinalize: mx_finalize() done\n",rank);
        #endif

	initialized=0;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeInit
 * Signature: (I[Ljava/lang/String;[II)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeInit
  (JNIEnv *env, jobject this, jint myRank, jobjectArray processNames, jintArray endpointsList, jint boardid)
{
	nprocs = (*env)->GetArrayLength(env,endpointsList);
  	char** pNames = (char**)calloc(nprocs, sizeof(char*));
  	int i;
  	char *pName;
	int *endpointsIDs;
	mx_return_t rc;
	uint64_t nic_id;

	rank=myRank;

	/* Get processes names */
	for (i=0; i<nprocs; i++) 
	{
     		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
     		pNames[i] = (char *)(*env)->GetStringUTFChars(env,(jstring)pName,0);
  	}

  	/* Init OpenMX */
        rc = mx_init();

        if(rc != MX_SUCCESS && rc != MX_ALREADY_INITIALIZED)
        {
                fprintf(stderr,"Rank %d->nativeInit: Error in mx_init(): %s\n",rank,mx_strerror(rc));
                exit(-1);
        }

        #ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: mx_init() done\n",rank);
        #endif

   	/* Change the default error handler (default is MX_ERRORS_ARE_FATAL) */
        mx_set_error_handler(MX_ERRORS_RETURN);

	/* Get endpoints ids */
	endpointsIDs=(*env)->GetIntArrayElements(env, endpointsList, 0);

	/* Open an endpoint */
	rc = mx_open_endpoint(boardid, endpointsIDs[myRank], filter, 0, 0, &endpoint);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeInit: Error in mx_open_endpoint(): %s\n",rank,mx_strerror(rc));
		mx_finalize();
		exit(-1);
	}

	rc = mx_hostname_to_nic_id(pNames[myRank], &nic_id);

   	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeInit: Error in mx_hostname_to_nic_id(): %s (%s)\n",rank,pNames[myRank],mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeInit: mx_open_endpoint() done with id %d on NIC with boardid %d and nic_id 0%x%x\n",rank,endpointsIDs[myRank],boardid,MX_U32(nic_id),MX_L32(nic_id));
	#endif

	if((peer_endpoints_addr = (mx_endpoint_addr_t *) calloc(nprocs,sizeof(mx_endpoint_addr_t))) == NULL)
	{
		perror("nativeInit: Error in calloc");
		nativeFinalize();
		exit(-1);
	}

 	/* Connect loop */
	for(i=0;i<nprocs;i++) 
	{
		rc = mx_hostname_to_nic_id(pNames[i], &nic_id);

   		if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeInit: Error in mx_hostname_to_nic_id(): %s (%s)\n",rank,pNames[i],mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

		#ifdef DEBUG4
		fprintf(stderr,"Rank %d->nativeInit: hostname %s with rank %d has nic_id 0%x%x\n",rank,pNames[i],i,MX_U32(nic_id),MX_L32(nic_id));
		#endif

		int num_retry=0;

		#ifdef DEBUG4
		fprintf(stderr,"Rank %d->nativeInit: Connecting to <%s> with rank %d and endpointID %d\n",rank,pNames[i],i,endpointsIDs[i]);
		#endif

		double curTime,startTime;
		int connected=0;
		startTime=getTime();

		do
		{
			rc = mx_connect(endpoint, nic_id, endpointsIDs[i], filter, MX_INFINITE, &peer_endpoints_addr[i]);

			if(rc == MX_SUCCESS)
			{
				connected=1;
				break;
			}
			else
			{
				if(rc == MX_TIMEOUT || rc == MX_CONNECTION_FAILED)
				{
					curTime=getTime();
					continue;
				}

				if(rc != MX_TIMEOUT && rc != MX_CONNECTION_FAILED)
				{
					fprintf(stderr,"Rank %d->nativeInit: Error in mx_connect(): %s\n",rank,mx_strerror(rc));
	                                nativeFinalize();
        	                        exit(-1);
				}
			}
		}while((curTime - startTime) < MX_CONNECTION_TIMEOUT);

		if(connected)
		{
			#ifdef DEBUG4
			fprintf(stderr,"Rank %d->nativeInit: Connected to <%s> with rank %d and endpointID %d using peer_endpoints_addr[%d]\n",rank,pNames[i],i,endpointsIDs[i],i);
			#endif
		}
		else
		{
			fprintf(stderr,"Rank %d->nativeInit: Error in mx_connect(): MX_CONNECTION_TIMEOUT exceeded\n",rank);
                        nativeFinalize();
   	                exit(-1);
		}
	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: Connect loop done\n",rank);
        #endif

	(*env)->ReleaseIntArrayElements(env,endpointsList,endpointsIDs,JNI_ABORT);
	for (i=0; i<nprocs; i++) 
	{
		pName =(char *)(*env)->GetObjectArrayElement(env,processNames,i);
		(*env)->ReleaseStringUTFChars(env,(jstring)pName,pNames[i]);
  	}
	free(pNames);

	nativeBarrier();

	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeInit: init done\n",rank);
        #endif

	initialized=1;
}

/*
 * The array of a non-blocking operation is the program's until the request completes, and the garbage collector may move it in the meantime, but
 * MX reads or writes the memory that it is given after the call has returned. So a send copies the data when it is posted, and a receive gets a
 * buffer of its own that is copied to the array when the request completes (a global reference keeps the array until then). The request keeps the
 * pointer in its field "pending", and the operation that completes the request takes it from there.
 */
typedef struct
{
	void *data;	/* The data that MX reads (send) or writes (receive) */
	jarray array;	/* Global reference to the array of a receive, NULL for a send */
	size_t offset;	/* Where the received data goes in the array (bytes) */
	size_t bytes;	/* Size of the buffer */
} mxdev_pending;

static mxdev_pending *mxdev_new_pending(size_t bytes)
{
	mxdev_pending *pending = malloc(sizeof(mxdev_pending));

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
		fprintf(stderr,"Rank %d->mxdev: cannot allocate %lu bytes for a non-blocking operation\n",rank,(unsigned long)bytes);
		nativeFinalize();
		exit(-1);
	}

	return pending;
}

static void mxdev_set_pending(JNIEnv *env, jobject req, mxdev_pending *pending)
{
	(*env)->SetLongField(env,req,FID_xxdev_mxdev_MXRequest_pending,(jlong)(intptr_t)pending);
}

static mxdev_pending *mxdev_take_pending(JNIEnv *env, jobject req)
{
	mxdev_pending *pending = (mxdev_pending *)(intptr_t)(*env)->GetLongField(env,req,FID_xxdev_mxdev_MXRequest_pending);

	if(pending != NULL)
		mxdev_set_pending(env,req,NULL);

	return pending;
}

/* The request of a send has completed, so MX does not read the copy any more */
void mxdev_complete_send(JNIEnv *env, jobject req)
{
	mxdev_pending *pending = mxdev_take_pending(env,req);

	if(pending != NULL)
	{
		fmpj_copy_pool_put(pending->data);
		free(pending);
	}
}

/*
 * A message longer than the receive is an error of the process that receives (MPI_ERR_TRUNCATE) and the device goes on working: MX has stored what fits
 * (xfer_length, which is then the room of the receive) and consumed the whole message, so the receive can complete and the exception is only raised.
 */
void mxdev_throw_truncated(JNIEnv *env, int rankSrc, int tag, const mx_status_t *statusMX)
{
	char msg[192];
	jclass cls = (*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/XxDevTruncateException");

	if(cls == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	snprintf(msg,sizeof(msg),"Message truncated: the message from rank <%d> with tag <%d> has <%u> bytes, but the receive has room for <%u> bytes",
		rankSrc,tag,(unsigned)statusMX->msg_length,(unsigned)statusMX->xfer_length);

	if((*env)->ThrowNew(env,cls,msg) != 0)
	{
		nativeFinalize();
		exit(-1);
	}
}

/* A receive has completed with the given number of bytes: they go to the array */
void mxdev_complete_recv(JNIEnv *env, jobject req, size_t received)
{
	mxdev_pending *pending = mxdev_take_pending(env,req);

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

static mxdev_pending *mxdev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint length)
{
	mxdev_pending *pending = mxdev_new_pending(length);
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
	mx_return_t rc;
	mx_status_t statusMX;
	mx_segment_t buf_mx[1];
	mx_request_t requestHandle;
	uint64_t match_send;
	uint32_t result;

	MX_SET_SEND_BITS(match_send, context, rank, tag);

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	buf_mx[0].segment_ptr = ((char*)buffer)+offset;
	buf_mx[0].segment_length = length;

	rc = mx_isend(endpoint, buf_mx, 1, peer_endpoints_addr[rankDst], match_send, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeSend: Error in mx_isend(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeSend: mx_isend() done with rankDst %d tag %d context %d length %d bytes\n",rank,rankDst,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeSend: match_send U32 <0x%x>\n",rank,MX_U32(match_send));
	fprintf(stderr,"Rank %d->nativeSend: match_send L32 <0x%x>\n",rank,MX_L32(match_send));
	#endif

	do
	{
		rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	        if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeSend: Error in mx_test(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

	        /* A send to the process itself gets the truncation of the receive, which is an error of the receiver and not of the sender */
	        if(result && statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeSend: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
    	} while(!result);

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeSend: mx_test() done with rankDst %d tag %d context %d xfer_length %d bytes\n",rank,rankDst,tag,context,statusMX.xfer_length);
	#endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_segment_t buf_mx[1];
	mx_request_t requestHandle;
	uint64_t match_send;
	uint32_t result;

	MX_SET_SEND_BITS(match_send, context, rank, tag);

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	buf_mx[0].segment_ptr = ((char*)buffer)+offset;
	buf_mx[0].segment_length = length;

	rc = mx_issend(endpoint, buf_mx, 1, peer_endpoints_addr[rankDst], match_send, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeSsend: Error in mx_issend(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeSsend: mx_issend() done with rankDst %d tag %d context %d length %d bytes\n",rank,rankDst,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeSsend: match_send U32 <0x%x>\n",rank,MX_U32(match_send));
	fprintf(stderr,"Rank %d->nativeSsend: match_send L32 <0x%x>\n",rank,MX_L32(match_send)); 
	#endif

	do
	{
		rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	        if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeSsend: Error in mx_test(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

	        if(result && statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeSsend: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
    	} while(!result);

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeSsend: mx_test() done with rankDst %d tag %d context %d xfer_length %d bytes\n",rank,rankDst,tag,context,statusMX.xfer_length);
	#endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_segment_t buf_mx[1];
	mx_request_t requestHandle;
	uint64_t match_send;
	uint32_t result;

	MX_SET_SEND_BITS(match_send, context, rank, tag);

	mxdev_pending *pending = mxdev_copy_for_send(env,buf,offset,length);

	buf_mx[0].segment_ptr = pending->data;
	buf_mx[0].segment_length = length;

	rc = mx_isend(endpoint, buf_mx, 1, peer_endpoints_addr[rankDst], match_send, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeIsend: Error in mx_isend(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIsend: mx_isend() done with rankDst %d tag %d context %d length %d bytes\n",rank,rankDst,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeIsend: match_send U32 <0x%x>\n",rank,MX_U32(match_send));
	fprintf(stderr,"Rank %d->nativeIsend: match_send L32 <0x%x>\n",rank,MX_L32(match_send)); 
	#endif

	mxdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxdev_MXRequest_handle,(jlong)requestHandle);
}

void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_segment_t buf_mx[1];
	mx_request_t requestHandle;
	uint64_t match_send;
	uint32_t result;

	MX_SET_SEND_BITS(match_send, context, rank, tag);

	mxdev_pending *pending = mxdev_copy_for_send(env,buf,offset,length);

	buf_mx[0].segment_ptr = pending->data;
	buf_mx[0].segment_length = length;

	rc = mx_issend(endpoint, buf_mx, 1, peer_endpoints_addr[rankDst], match_send, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeIssend: Error in mx_isend(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIssend: mx_isend() done with rankDst %d tag %d context %d length %d bytes\n",rank,rankDst,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeIssend: match_send U32 <0x%x>\n",rank,MX_U32(match_send));
	fprintf(stderr,"Rank %d->nativeIssend: match_send L32 <0x%x>\n",rank,MX_L32(match_send)); 
	#endif

	mxdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxdev_MXRequest_handle,(jlong)requestHandle);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status)
{
	mx_return_t rc;
	mx_request_t requestHandle;
	mx_segment_t buf_mx[1];
	uint64_t match_recv, match_mask; 
	mx_status_t statusMX;
	uint32_t result;
	int truncated = 0;

	MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	buf_mx[0].segment_ptr = ((char*)buffer)+offset;
	buf_mx[0].segment_length = length;

	rc = mx_irecv(endpoint, buf_mx, 1, match_recv, match_mask, NULL, &requestHandle);

	if(rc != MX_SUCCESS)
	{
		fprintf(stderr,"Rank %d->nativeRecv: Error in mx_irecv(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeRecv: mx_irecv() done with rankSrc %d tag %d context %d length %d bytes\n",rank,rankSrc,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeRecv: match_mask U32 <0x%x>\n",rank,MX_U32(match_mask));
	fprintf(stderr,"Rank %d->nativeRecv: match_recv U32 <0x%x>\n",rank,MX_U32(match_recv));
	fprintf(stderr,"Rank %d->nativeRecv: match_mask L32 <0x%x>\n",rank,MX_L32(match_mask));
	fprintf(stderr,"Rank %d->nativeRecv: match_recv L32 <0x%x>\n",rank,MX_L32(match_recv)); 
	#endif

 	do
	{
		rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	        if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeRecv: Error in mx_test(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

	        if(result && statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeRecv: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
    	} while(!result);

	truncated = MX_IS_TRUNCATED(statusMX);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);

	MX_GET_SRC(statusMX.match_info,rankSrc)
	MX_GET_TAG(statusMX.match_info,tag)

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeRecv: mx_test() done with rankSrc %d tag %d context %d xfer_length %d bytes\n",rank,rankSrc,tag,context,statusMX.xfer_length);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,statusMX.xfer_length);

	/* The array has been released: JNI does not allow an exception to be thrown while it is held */
	if(truncated)
		mxdev_throw_truncated(env,rankSrc,tag,&statusMX);
}

void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	mx_return_t rc;
	mx_request_t requestHandle;
	mx_segment_t buf_mx[1];
	uint64_t match_recv, match_mask; 
	mx_status_t statusMX;
	uint32_t result;

	MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)

	mxdev_pending *pending = mxdev_new_pending(length);

	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;

	if(pending->array == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	buf_mx[0].segment_ptr = pending->data;
	buf_mx[0].segment_length = length;

	rc = mx_irecv(endpoint, buf_mx, 1, match_recv, match_mask, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeIrecv: Error in mx_irecv(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIrecv: mx_irecv() done with rankSrc %d tag %d context %d length %d bytes\n",rank,rankSrc,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeIrecv: match_mask U32 <0x%x>\n",rank,MX_U32(match_mask));
	fprintf(stderr,"Rank %d->nativeIrecv: match_recv U32 <0x%x>\n",rank,MX_U32(match_recv));
	fprintf(stderr,"Rank %d->nativeIrecv: match_mask L32 <0x%x>\n",rank,MX_L32(match_mask));
	fprintf(stderr,"Rank %d->nativeIrecv: match_recv L32 <0x%x>\n",rank,MX_L32(match_recv)); 
	#endif

	mxdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_mxdev_MXRequest_handle,(jlong)requestHandle);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	mx_return_t rc;
	mx_request_t requestHandle;
	mx_segment_t buf_mx[1];
	uint64_t match_recv, match_mask; 
	mx_status_t statusMX;
	uint32_t result;

	MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

	if(buffer == NULL)
	{
		nativeFinalize();
		exit(-1);
	}

	buf_mx[0].segment_ptr = buffer;
	buf_mx[0].segment_length = length;

	rc = mx_irecv(endpoint, buf_mx, 1, match_recv, match_mask, NULL, &requestHandle);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeIrecv: Error in mx_irecv(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIrecv: mx_irecv() done with rankSrc %d tag %d context %d length %d bytes\n",rank,rankSrc,tag,context,length);
	#endif
	#ifdef DEBUG5
	fprintf(stderr,"Rank %d->nativeIrecv: match_mask U32 <0x%x>\n",rank,MX_U32(match_mask));
	fprintf(stderr,"Rank %d->nativeIrecv: match_recv U32 <0x%x>\n",rank,MX_U32(match_recv));
	fprintf(stderr,"Rank %d->nativeIrecv: match_mask L32 <0x%x>\n",rank,MX_L32(match_mask));
	fprintf(stderr,"Rank %d->nativeIrecv: match_recv L32 <0x%x>\n",rank,MX_L32(match_recv)); 
	#endif

	(*env)->SetLongField(env,req,FID_xxdev_mxdev_MXRequest_handle,(jlong)requestHandle);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,rankDst,tag,context);
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeProbe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	mx_return_t rc;
	uint64_t match_recv, match_mask; 
	mx_status_t statusMX;
	uint32_t result;

	MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)

	rc = mx_probe(endpoint, MX_INFINITE, match_recv, match_mask, &statusMX, &result);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeProbe: Error in mx_probe(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	if(statusMX.code != MX_STATUS_SUCCESS)
	{
		fprintf(stderr,"Rank %d->nativeProbe: Error in mx_probe(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
		nativeFinalize();
		exit(-1);
	}

	MX_GET_SRC(statusMX.match_info,rankSrc)
	MX_GET_TAG(statusMX.match_info,tag)

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeProbe: mx_probe() done with rankSrc %d tag %d context %d size %d bytes\n",rank,rankSrc,tag,context,statusMX.xfer_length);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,statusMX.xfer_length);	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeIprobe
  (JNIEnv *env, jobject this, jint rankSrc, jint tag, jint context, jobject status)
{
	mx_return_t rc;
	uint64_t match_recv, match_mask; 
	mx_status_t statusMX;
	uint32_t result;

	MX_SET_RECV_BITS(match_recv, match_mask, context, rankSrc, tag)

	rc = mx_iprobe(endpoint, match_recv, match_mask, &statusMX, &result);

	if(rc != MX_SUCCESS) 
	{
		fprintf(stderr,"Rank %d->nativeIprobe: Error in mx_iprobe(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIprobe: mx_iprobe() done with result %d\n",rank,result);
	#endif

	if(result == 0)
		return 0;

	if(statusMX.code != MX_STATUS_SUCCESS)
	{
		fprintf(stderr,"Rank %d->nativeIprobe: Error in mx_iprobe(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
		nativeFinalize();
		exit(-1);
	}

	MX_GET_SRC(statusMX.match_info,rankSrc)
	MX_GET_TAG(statusMX.match_info,tag)

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIprobe: mx_iprobe() done with rankSrc %d tag %d context %d size %d bytes\n",rank,rankSrc,tag,context,statusMX.xfer_length);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,statusMX.xfer_length);
	return 1;	
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	nativeFinalize();
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXDevice
 * Method:    nativeDeviceInit
 * Signature: ()I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_nativeDeviceInit
  (JNIEnv *env, jclass device, jint boardid)
{
	mx_return_t rc;
	uint32_t nics;
	uint32_t numEndpoints;

	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_mxdev_MXRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/mxdev/MXRequest"));
	
	/* Field ID cache */
	FID_xxdev_mxdev_MXRequest_handle = (*env)->GetFieldID(env,CL_xxdev_mxdev_MXRequest,"handle","J");
	FID_xxdev_mxdev_MXRequest_pending = (*env)->GetFieldID(env,CL_xxdev_mxdev_MXRequest,"pending","J");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");

	/* At this moment we dont know the rank */

     	/* Init OpenMX */
        rc = mx_init();

        if(rc != MX_SUCCESS && rc != MX_ALREADY_INITIALIZED)
        {
                fprintf(stderr,"nativeDeviceInit: Error in mx_init(): %s\n",mx_strerror(rc));
                exit(-1);
        }

        #ifdef DEBUG4
        fprintf(stderr,"nativeDeviceInit: mx_init() done\n");
        #endif

        /* Change the default error handler (default is MX_ERRORS_ARE_FATAL) */
        mx_set_error_handler(MX_ERRORS_RETURN);

        /* Retrieve some info */
        rc = mx_get_info(NULL,MX_NIC_COUNT,NULL,0,&nics,sizeof(uint32_t));

        if(rc != MX_SUCCESS)
        {
                fprintf(stderr,"nativeDeviceInit: Error in mx_get_info(): %s\n",mx_strerror(rc));
		mx_finalize();
                exit(-1);
        }

        if(nics<=0)
        {
                fprintf(stderr,"nativeDeviceInit: Error: no NICs availables. Please check your MX configuration\n");
		mx_finalize();
                exit(-1);
        }

		if(boardid+1 > nics)
		{
			fprintf(stderr,"nativeDeviceInit: Error: BoardID is %d but only %d NICs are available. Please check your MX configuration\n",boardid,nics);
			mx_finalize();
			exit(-1);
		}
		
        rc = mx_get_info(NULL,MX_MAX_NATIVE_ENDPOINTS,NULL,0,&numEndpoints,sizeof(uint32_t));

        if(rc != MX_SUCCESS)
        {
                fprintf(stderr,"nativeDeviceInit: Error in mx_get_info(): %s\n",mx_strerror(rc));
		mx_finalize();
                exit(-1);
        }

        #ifdef DEBUG4
        fprintf(stderr,"nativeDeviceInit: BoardID is %d, number of NICs is %d and maximum number of endpoints per NIC is %d\n",boardid,nics,numEndpoints);
        #endif
	
	return numEndpoints;
}

void nativeBarrier()
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_segment_t buf_mx[1];
	mx_request_t requestHandle;
	uint64_t match_send;
	uint32_t result;
	uint64_t match_recv, match_mask; 
	int i;
	int ping=rank;

  	#ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeBarrier init\n",rank);
        #endif

	buf_mx[0].segment_ptr = &ping;
	buf_mx[0].segment_length = sizeof(jint);

        if(rank == 0)
        {
                for(i=1;i<nprocs;i++)
                {
         		MX_SET_RECV_BITS(match_recv, match_mask, MX_CONTEXT_BARRIER, es_udc_gac_fastmpj_xxdev_mxdev_MXDevice_ANY_SOURCE, MX_TAG_BARRIER)
			rc = mx_irecv(endpoint, buf_mx, 1, match_recv, match_mask, NULL, &requestHandle);

			if(rc != MX_SUCCESS) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_irecv(): %s\n",rank,mx_strerror(rc));
				nativeFinalize();
				exit(-1);
			}

			rc = mx_wait(endpoint, &requestHandle, MX_INFINITE, &statusMX, &result);  

			if(rc != MX_SUCCESS) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): %s\n",rank,mx_strerror(rc));
				nativeFinalize();
				exit(-1);
			}

			if(statusMX.code != MX_STATUS_SUCCESS)
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
				nativeFinalize();
				exit(-1);
			}
                        #ifdef DEBUG3
                        fprintf(stderr,"Rank %d receives from rank %d\n",rank,ping);
                        #endif
                }
                for(i=1;i<nprocs;i++)
                {
                	MX_SET_SEND_BITS(match_send, MX_CONTEXT_BARRIER, rank, MX_TAG_BARRIER);
			rc = mx_isend(endpoint, buf_mx, 1, peer_endpoints_addr[i], match_send, NULL, &requestHandle);

			if(rc != MX_SUCCESS) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_isend(): %s\n",rank,mx_strerror(rc));
				nativeFinalize();
				exit(-1);
			}

			rc = mx_wait(endpoint, &requestHandle, MX_INFINITE, &statusMX, &result);

			if(rc != MX_SUCCESS) 
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): %s\n",rank,mx_strerror(rc));
				nativeFinalize();
				exit(-1);
			}

			if(statusMX.code != MX_STATUS_SUCCESS)
			{
				fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
				nativeFinalize();
				exit(-1);
			}
                        #ifdef DEBUG3
                        fprintf(stderr,"Rank %d sends to rank %d\n",rank,i);
                        #endif
                }
        }
        else
        {
        	MX_SET_SEND_BITS(match_send, MX_CONTEXT_BARRIER, rank, MX_TAG_BARRIER);
		rc = mx_isend(endpoint, buf_mx, 1, peer_endpoints_addr[0], match_send, NULL, &requestHandle);

		if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_isend(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

		rc = mx_wait(endpoint, &requestHandle, MX_INFINITE, &statusMX, &result);

		if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

		if(statusMX.code != MX_STATUS_SUCCESS)
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
                #ifdef DEBUG3
                fprintf(stderr,"Rank %d sends to rank 0\n",rank);
                #endif
            
                MX_SET_RECV_BITS(match_recv, match_mask, MX_CONTEXT_BARRIER, 0, MX_TAG_BARRIER)
		rc = mx_irecv(endpoint, buf_mx, 1, match_recv, match_mask, NULL, &requestHandle);

		if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_irecv(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

		rc = mx_wait(endpoint, &requestHandle, MX_INFINITE, &statusMX, &result);  

		if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

		if(statusMX.code != MX_STATUS_SUCCESS)
		{
			fprintf(stderr,"Rank %d->nativeBarrier: Error in mx_wait(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
                #ifdef DEBUG3
                fprintf(stderr,"Rank %d receives from rank %d\n",rank,ping);
                #endif
	}
        #ifdef DEBUG
        fprintf(stderr,"Rank %d->nativeBarrier end\n",rank);
        #endif
}

