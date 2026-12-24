#include <jni.h>
#include <jvmti.h>
#include "es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice.h"
#include <ibvx.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>

static JavaVM *jvm;

jclass   CL_xxdev_Status;
jclass	 CL_xxdev_ibvdev_IBVRequest;

jfieldID FID_xxdev_ibvdev_IBVRequest_handle;
jfieldID FID_xxdev_ibvdev_IBVRequest_pending;
jfieldID FID_xxdev_ibvdev_IBVRequest_waitcalled;
jfieldID FID_xxdev_request_status;
jfieldID FID_xxdev_status_rank;
jfieldID FID_xxdev_status_tag;
jfieldID FID_xxdev_status_bytes;
jfieldID FID_xxdev_status_numObj;


/* The virtual machine tells the library when it is going to collect the garbage */
static int collectionsNoticed = 0;

static void JNICALL collectionStarts(jvmtiEnv *jvmti)
{
	IBV_MemoryMayHaveMoved();
}

/*
 * ibvx keeps the arrays of the large messages registered, by address, and the virtual machine can give the memory of the heap back to the system and take it
 * again at the same addresses, with other memory behind. The memory of an array cannot be given back before a collection finds that the array is garbage, and an array does
 * not move while an operation uses it, so it is enough to forget at the start of each collection what was registered before. A library that is not an agent
 * can ask for that event too.
 */
static int noticeCollections(void)
{
	jvmtiEnv *jvmti;
	jvmtiCapabilities capabilities;
	jvmtiEventCallbacks callbacks;

	memset(&capabilities,0,sizeof(capabilities));
	memset(&callbacks,0,sizeof(callbacks));
	capabilities.can_generate_garbage_collection_events=1;
	callbacks.GarbageCollectionStart=collectionStarts;

	return (*jvm)->GetEnv(jvm,(void **)&jvmti,JVMTI_VERSION_1_2) == JNI_OK
		&& (*jvmti)->AddCapabilities(jvmti,&capabilities) == JVMTI_ERROR_NONE
		&& (*jvmti)->SetEventCallbacks(jvmti,&callbacks,sizeof(callbacks)) == JVMTI_ERROR_NONE
		&& (*jvmti)->SetEventNotificationMode(jvmti,JVMTI_ENABLE,JVMTI_EVENT_GARBAGE_COLLECTION_START,NULL) == JVMTI_ERROR_NONE;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
	JNIEnv *env;        
	jvm=vm; 

  	if (JNI_OK!=(*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_4))
    		exit(-1);

	collectionsNoticed=noticeCollections();

	return JNI_VERSION_1_4;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeInit
 * Signature: (Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeInit
  (JNIEnv *env, jobject jthis, jstring rank, jstring nprocs, jstring machineFile, jstring psl, jstring port, jboolean onlyInCollections)
{
	int argc = 4;
	char **argv = (char**)calloc(argc,sizeof(char*));
	char *rndv_threshold = NULL;
	char *ibvx_port = NULL;

	argv[0] = NULL;
	argv[1] = (char *)(*env)->GetStringUTFChars(env,rank,0);
	argv[2] = (char *)(*env)->GetStringUTFChars(env,nprocs,0);
	argv[3] = (char *)(*env)->GetStringUTFChars(env,machineFile,0);
	rndv_threshold = (char *)(*env)->GetStringUTFChars(env,psl,0);
	ibvx_port = (char *)(*env)->GetStringUTFChars(env,port,0);

 	if(setenv("IBVX_RNDV_THRESHOLD", rndv_threshold, 1)==-1)
	{
		perror("nativeInit->setenv (IBVX_RNDV_THRESHOLD)");
		exit(-1);
	}

	if(setenv("IBVX_INIT_PORT", ibvx_port, 1)==-1)
	{
		perror("nativeInit->setenv (IBVX_INIT_PORT)");
		exit(-1);
	}

	/* The cache of registered memory needs to know when the memory of the heap may be given back: without that, each large message registers its own */
	if((!onlyInCollections || !collectionsNoticed) && setenv("IBVX_RCACHE", "0", 1)==-1)
	{
		perror("nativeInit->setenv (IBVX_RCACHE)");
		exit(-1);
	}

	/* Init IBVX */
	if(IBV_Init(&argc,argv)==-1)
		exit(-1);

	(*env)->ReleaseStringUTFChars(env,rank,argv[1]);
	(*env)->ReleaseStringUTFChars(env,nprocs,argv[2]);
	(*env)->ReleaseStringUTFChars(env,machineFile,argv[3]);
	(*env)->ReleaseStringUTFChars(env,psl,rndv_threshold);
	(*env)->ReleaseStringUTFChars(env,port,ibvx_port);
	free(argv);
}

/*
 * The array of a non-blocking operation is the program's until the request completes, and the garbage collector may move it in the meantime, but
 * ibvx reads or writes the memory that it was given after the call has returned. So a send that ibvx finishes later uses a buffer of the copy pool
 * of ibvx instead: the data are copied when it is posted. Only an eager send to another process, which ibvx copies before it returns, uses the array
 * directly. A receive has no buffer at all: ibvx gives the data of the message to ibvdev_sink, which copies them from the memory where they are (the
 * buffer of ibvx where an eager message arrived, memory of the copy pool for a rendezvous one, the buffer of the sender for a message from the same
 * process) to the array, so that they are copied once, and a global reference keeps the array until the request completes. The request keeps the
 * pointer in its field "pending", and the operation that completes the request takes it from there.
 */
typedef struct
{
	void *data;	/* Buffer of the copy pool of a send, NULL for a receive */
	jarray array;	/* Array of a receive, NULL for a send: a global reference, or a local one in the receive that completes at once (nativeIrecv) */
	size_t offset;	/* Where the received data goes in the array (bytes) */
	size_t bytes;	/* Size of the receive */
	int delivered;	/* ibvdev_sink has copied the data to the array */
} ibvdev_pending;

static ibvdev_pending *ibvdev_new_pending(size_t bytes)
{
	ibvdev_pending *pending = malloc(sizeof(ibvdev_pending));

	if(pending == NULL)
		exit(-1);

	pending->data = IBV_GetCopyBuffer(bytes);

	if(pending->data == NULL)
		exit(-1);

	pending->array = NULL;
	pending->offset = 0;
	pending->bytes = bytes;
	pending->delivered = 0;

	return pending;
}

static void ibvdev_set_pending(JNIEnv *env, jobject req, ibvdev_pending *pending)
{
	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_pending,(jlong)(intptr_t)pending);
}

static ibvdev_pending *ibvdev_take_pending(JNIEnv *env, jobject req)
{
	ibvdev_pending *pending = (ibvdev_pending *)(intptr_t)(*env)->GetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_pending);

	if(pending != NULL)
		ibvdev_set_pending(env,req,NULL);

	return pending;
}

/* The buffer of a send is free again: the request has completed, so ibvx does not read it any more */
void ibvdev_complete_send(JNIEnv *env, jobject req)
{
	ibvdev_pending *pending = ibvdev_take_pending(env,req);

	if(pending != NULL)
	{
		IBV_PutCopyBuffer(pending->data);
		free(pending);
	}
}

/*
 * The data of an eager message are copied to the array of the receive, from the buffer of ibvx where they arrived. ibvx calls it from IBV_Irecv,
 * IBV_Test or IBV_Wait, on the thread of a native method of Java, so the JNIEnv of the thread is there.
 */
static void ibvdev_sink(void *arg, const void *data, uint32_t bytes)
{
	ibvdev_pending *pending = (ibvdev_pending *)arg;
	JNIEnv *env;

	if(bytes > pending->bytes)
		bytes = pending->bytes;

	if(bytes > 0)
	{
		void *array;

		if((*jvm)->GetEnv(jvm,(void**)&env,JNI_VERSION_1_4) != JNI_OK)
			exit(-1);

		array = (*env)->GetPrimitiveArrayCritical(env,pending->array,0);

		if(array == NULL)
			exit(-1);

		memcpy(((char*)array)+pending->offset,data,bytes);
		(*env)->ReleasePrimitiveArrayCritical(env,pending->array,array,0);
	}

	pending->delivered = 1;
}

/* A receive has completed: ibvx has given its data to ibvdev_sink, so only the reference to the array is left */
void ibvdev_complete_recv(JNIEnv *env, jobject req)
{
	ibvdev_pending *pending = ibvdev_take_pending(env,req);

	if(pending == NULL)
		return;

	if(!pending->delivered)
	{
		fprintf(stderr,"ibvdev: a receive has completed and ibvx has not given its data to the sink\n");
		exit(-1);
	}

	(*env)->DeleteGlobalRef(env,pending->array);
	free(pending);
}

/*
 * A message longer than the receive is an error of the process that receives (MPI_ERR_TRUNCATE) and the device goes on working: ibvx has stored
 * what fits (status->bytes) and consumed the whole message, so the receive can complete and the exception is only raised.
 */
void ibvdev_throw_truncated(JNIEnv *env, const ibv_status_t *status)
{
	char msg[192];
	jclass cls = (*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/XxDevTruncateException");

	if(cls == NULL)
		exit(-1);

	snprintf(msg,sizeof(msg),"Message truncated: the message from rank <%u> with tag <%u> has <%u> bytes, but the receive has room for <%u> bytes",
		(unsigned)status->rankSrc,(unsigned)status->tag,(unsigned)status->msg_bytes,(unsigned)status->bytes);

	if((*env)->ThrowNew(env,cls,msg) != 0)
		exit(-1);
}

static ibvdev_pending *ibvdev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint length)
{
	ibvdev_pending *pending = ibvdev_new_pending(length);
	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	memcpy(pending->data,((char*)buffer)+offset,length);
	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);

	return pending;
}

void nativeSend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	if(IBV_Send(((char*)buffer)+offset,length,rankDst,tag,context)==-1)
		exit(-1);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);
	
	if(IBV_Ssend(((char*)buffer)+offset,length,rankDst,tag,context)==-1)
		exit(-1);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	ibv_request_t request;

	if(IBV_IsendCopies(length,rankDst))
	{
		void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

		if(buffer == NULL)
			exit(-1);

		if(IBV_Isend(((char*)buffer)+offset,length,rankDst,tag,context,&request)==-1)
			exit(-1);

		(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
	}
	else
	{
		ibvdev_pending *pending = ibvdev_copy_for_send(env,buf,offset,length);

		if(IBV_Isend(pending->data,length,rankDst,tag,context,&request)==-1)
			exit(-1);

		ibvdev_set_pending(env,req,pending);
	}

	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_handle,(jlong)request);
}

void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	ibv_request_t request;

	/* A small message is copied by ibvx before the call returns (it completes later, when the receiver has matched it) */
	if(IBV_IssendCopies(length,rankDst))
	{
		void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

		if(buffer == NULL)
			exit(-1);

		if(IBV_Issend(((char*)buffer)+offset,length,rankDst,tag,context,&request)==-1)
			exit(-1);

		(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
	}
	else
	{
		ibvdev_pending *pending = ibvdev_copy_for_send(env,buf,offset,length);

		if(IBV_Issend(pending->data,length,rankDst,tag,context,&request)==-1)
			exit(-1);

		ibvdev_set_pending(env,req,pending);
	}

	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_handle,(jlong)request);
}

/*
 * The serialization of some objects goes always through a copy (its array is a new one that nobody else uses), and the number of objects travels with
 * the message, so a probe can tell it without receiving it.
 */
static void nativeSendObjects(JNIEnv *env, jbyteArray buf, jint objects, jint rankDst, jint tag, jint context, jobject req, int synchronous)
{
	ibv_request_t request;
	jint length = (*env)->GetArrayLength(env,buf);
	ibvdev_pending *pending = ibvdev_copy_for_send(env,buf,0,length);
	int rc;

	if(synchronous)
		rc = IBV_IssendObjects(pending->data,length,objects,rankDst,tag,context,&request);
	else
		rc = IBV_IsendObjects(pending->data,length,objects,rankDst,tag,context,&request);

	if(rc == -1)
		exit(-1);

	ibvdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_handle,(jlong)request);
}

JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendObjects
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint objects, jobject req)
{
	nativeSendObjects(env,buf,objects,rankDst,tag,context,req,0);
}

JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendObjects
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint objects, jobject req)
{
	nativeSendObjects(env,buf,objects,rankDst,tag,context,req,1);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status)
{
	ibv_status_t ibv_status;
	int tagIBV = tag;
	int rankSrcIBV = rankSrc;

	if(tagIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_TAG)
		tagIBV = IBVX_ANY_TAG;

	if(rankSrcIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_SOURCE)
		rankSrcIBV = IBVX_ANY_RANK;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	if(IBV_Recv(((char*)buffer)+offset,length,rankSrcIBV,tagIBV,context,&ibv_status)==-1)
		exit(-1);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes);

	if(ibv_status.msg_bytes > ibv_status.bytes)
		ibvdev_throw_truncated(env,&ibv_status);
}

/*
 * A receive of a message that has already arrived completes inside this call: ibvx gives the data to ibvdev_sink, which copies them to the array,
 * and no request, buffer of the pool or global reference is needed. The Java request is left completed (handle 0, waitcalled 1, status filled), as
 * after a wait. With fast == 0 (the receive of the data of a message of objects, which the Java request completes by itself) or if the message is not
 * there, the receive is posted, with a global reference to the array for ibvdev_sink.
 */
void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req, int fast)
{
	ibv_request_t request;
	int tagIBV = tag;
	int rankSrcIBV = rankSrc;

	if(tagIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_TAG)
		tagIBV = IBVX_ANY_TAG;

	if(rankSrcIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_SOURCE)
		rankSrcIBV = IBVX_ANY_RANK;

	if(fast)
	{
		ibv_status_t ibv_status;
		ibvdev_pending now = {NULL, buf, offset, length, 0};
		int rc = IBV_TryRecvEager(NULL,length,rankSrcIBV,tagIBV,context,ibvdev_sink,&now,&ibv_status);

		if(rc == -1)
			exit(-1);

		if(rc == 1)
		{
			jobject status = (*env)->GetObjectField(env,req,FID_xxdev_request_status);

			(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
			(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
			(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes);
			(*env)->SetIntField(env,req,FID_xxdev_ibvdev_IBVRequest_waitcalled,1);
			(*env)->DeleteLocalRef(env,status);
			return;
		}
	}

	ibvdev_pending *pending = malloc(sizeof(ibvdev_pending));

	if(pending == NULL)
		exit(-1);

	pending->data = NULL;
	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;
	pending->bytes = length;
	pending->delivered = 0;

	if(pending->array == NULL)
		exit(-1);

	if(IBV_IrecvSink(length,rankSrcIBV,tagIBV,context,ibvdev_sink,pending,&request)==-1)
		exit(-1);

	ibvdev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_handle,(jlong)request);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	ibv_request_t request;
	int tagIBV = tag;
	int rankSrcIBV = rankSrc;

	if(tagIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_TAG)
		tagIBV = IBVX_ANY_TAG;

	if(rankSrcIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_SOURCE)
		rankSrcIBV = IBVX_ANY_RANK;

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

	if(buffer == NULL)
		exit(-1);

	if(IBV_Irecv(buffer,length,rankSrcIBV,tagIBV,context,&request)==-1)
		exit(-1);
	
	(*env)->SetLongField(env,req,FID_xxdev_ibvdev_IBVRequest_handle,(jlong)request);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,rankDst,tag,context);
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,rankDst,tag,context);	
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVSendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,req,1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeProbe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	ibv_status_t ibv_status;
	int tagIBV = tag;
	int rankSrcIBV = rankSrc;

	if(tagIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_TAG)
		tagIBV = IBVX_ANY_TAG;

	if(rankSrcIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_SOURCE)
		rankSrcIBV = IBVX_ANY_RANK;

	if(IBV_Probe(rankSrcIBV,tagIBV,context,&ibv_status) == -1)
		exit(-1);

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes);
	(*env)->SetIntField(env,status,FID_xxdev_status_numObj,ibv_status.objects);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeIprobe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	ibv_status_t ibv_status;
	int tagIBV = tag;
	int rankSrcIBV = rankSrc;
	int rc = 0;

	if(tagIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_TAG)
		tagIBV = IBVX_ANY_TAG;

	if(rankSrcIBV == es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_ANY_SOURCE)
		rankSrcIBV = IBVX_ANY_RANK;

	if((rc=IBV_Iprobe(rankSrcIBV,tagIBV,context,&ibv_status)) == -1)
		exit(-1);

	if(rc == 0)
		return 0;

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes);
	(*env)->SetIntField(env,status,FID_xxdev_status_numObj,ibv_status.objects);

	return 1;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	/* Finish IBVX */
	if(IBV_Finalize() == -1)
		exit(-1);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice
 * Method:    nativeDeviceInit
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice_nativeDeviceInit
  (JNIEnv *env, jclass device)
{
	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_ibvdev_IBVRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/ibvdev/IBVRequest"));
	
	/* Field ID cache */
	FID_xxdev_ibvdev_IBVRequest_handle = (*env)->GetFieldID(env,CL_xxdev_ibvdev_IBVRequest,"handle","J");
	FID_xxdev_ibvdev_IBVRequest_pending = (*env)->GetFieldID(env,CL_xxdev_ibvdev_IBVRequest,"pending","J");
	FID_xxdev_ibvdev_IBVRequest_waitcalled = (*env)->GetFieldID(env,CL_xxdev_ibvdev_IBVRequest,"waitcalled","I");
	FID_xxdev_request_status = (*env)->GetFieldID(env,CL_xxdev_ibvdev_IBVRequest,"status","Les/udc/gac/fastmpj/xxdev/Status;");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");
	FID_xxdev_status_numObj = (*env)->GetFieldID(env,CL_xxdev_Status,"numObj","I");
}
