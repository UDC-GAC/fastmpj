#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include "es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice.h"
#include "xxdev_ugnidev.h"
#include "ugnidev.h"


jclass   CL_xxdev_Status;
jclass	 CL_xxdev_ugnidev_UGNIRequest;

jfieldID FID_xxdev_ugnidev_UGNIRequest_handle;
jfieldID FID_xxdev_ugnidev_UGNIRequest_pending;
jfieldID FID_xxdev_status_rank;
jfieldID FID_xxdev_status_tag;
jfieldID FID_xxdev_status_bytes;

uint32_t myRank;
uint32_t nranks;
uint32_t local_nranks;

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeInit
 * Signature: (IIILjava/lang/String;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeInit
  (JNIEnv *env, jobject this, jint rank, jint nprocs, jint local_nprocs, jstring hostfile)
{
	ugnidev_error_t rc;
	char *hostfile_path;

	myRank = rank;
	nranks = nprocs;
	local_nranks = local_nprocs;
	hostfile_path = (char *)(*env)->GetStringUTFChars(env,hostfile,0);

	rc = UGNIDEV_Init(myRank, nranks, local_nranks, hostfile_path);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Init returned error code %d\n", myRank, rc);
		exit(-1);
	}

	(*env)->ReleaseStringUTFChars(env,hostfile,hostfile_path);
}

/*
 * The array of a non-blocking operation is the program's until the request completes, and the garbage collector may move it in the meantime, but
 * ugnidev reads or writes the memory that it is given after the call has returned. So a send copies the data when it is posted, and a receive gets
 * a buffer of its own that is copied to the array when the request completes (a global reference keeps the array until then). The request keeps the
 * pointer in its field "pending", and the operation that completes the request takes it from there.
 *
 * The buffers are registered by the registration cache of ugnidev, which goes by address, so they are never given back to the system while the
 * process runs (a buffer that was freed and allocated again at the same address, or unmapped, would keep a stale registration): a released buffer
 * waits in a list to be used again. The memory that is kept is the most that was in flight at one time.
 */
#define UGNIDEV_COPY_MIN_CLASS	4096u
#define UGNIDEV_COPY_POW2_MAX	(1u<<20)

typedef struct ugnidev_copy_buffer
{
	void *data;
	size_t size;
	int in_use;
	struct ugnidev_copy_buffer *next;
} ugnidev_copy_buffer;

typedef struct
{
	ugnidev_copy_buffer *buffer;	/* The data that ugnidev reads (send) or writes (receive) */
	jarray array;			/* Global reference to the array of a receive, NULL for a send */
	size_t offset;			/* Where the received data goes in the array (bytes) */
	size_t bytes;			/* Size of the receive or the send */
} ugnidev_pending;

static ugnidev_copy_buffer *ugnidev_copy_pool = NULL;

/* Powers of two up to 1 MiB and multiples of 1 MiB above it: the waste stays below a half */
static size_t ugnidev_copy_class(size_t bytes)
{
	size_t cls = UGNIDEV_COPY_MIN_CLASS;

	if(bytes > UGNIDEV_COPY_POW2_MAX)
		return ((bytes + UGNIDEV_COPY_POW2_MAX - 1) / UGNIDEV_COPY_POW2_MAX) * UGNIDEV_COPY_POW2_MAX;

	while(cls < bytes)
		cls <<= 1;

	return cls;
}

static ugnidev_copy_buffer *ugnidev_get_copy_buffer(size_t bytes)
{
	size_t cls = ugnidev_copy_class(bytes);
	ugnidev_copy_buffer *buf;

	for(buf = ugnidev_copy_pool; buf != NULL; buf = buf->next)
	{
		if(!buf->in_use && buf->size == cls)
		{
			buf->in_use = 1;
			return buf;
		}
	}

	buf = malloc(sizeof(ugnidev_copy_buffer));

	if(buf == NULL || posix_memalign(&buf->data, UGNIDEV_COPY_MIN_CLASS, cls) != 0)
	{
		fprintf(stderr, "Rank %u->ugnidev: cannot allocate %lu bytes for a non-blocking operation\n", myRank, (unsigned long)cls);
		exit(-1);
	}

	buf->size = cls;
	buf->in_use = 1;
	buf->next = ugnidev_copy_pool;
	ugnidev_copy_pool = buf;

	return buf;
}

static ugnidev_pending *ugnidev_new_pending(size_t bytes)
{
	ugnidev_pending *pending = malloc(sizeof(ugnidev_pending));

	if(pending == NULL)
		exit(-1);

	pending->buffer = ugnidev_get_copy_buffer(bytes);
	pending->array = NULL;
	pending->offset = 0;
	pending->bytes = bytes;

	return pending;
}

static void ugnidev_set_pending(JNIEnv *env, jobject req, ugnidev_pending *pending)
{
	(*env)->SetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_pending,(jlong)(intptr_t)pending);
}

static ugnidev_pending *ugnidev_take_pending(JNIEnv *env, jobject req)
{
	ugnidev_pending *pending = (ugnidev_pending *)(intptr_t)(*env)->GetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_pending);

	if(pending != NULL)
		ugnidev_set_pending(env,req,NULL);

	return pending;
}

/* The request of a send has completed, so ugnidev does not read the copy any more */
void ugnidev_complete_send(JNIEnv *env, jobject req)
{
	ugnidev_pending *pending = ugnidev_take_pending(env,req);

	if(pending != NULL)
	{
		pending->buffer->in_use = 0;
		free(pending);
	}
}

/* A receive has completed with the given number of bytes: they go to the array */
void ugnidev_complete_recv(JNIEnv *env, jobject req, size_t received)
{
	ugnidev_pending *pending = ugnidev_take_pending(env,req);

	if(pending == NULL)
		return;

	if(received > pending->bytes)
		received = pending->bytes;

	if(received > 0)
	{
		void *array = (*env)->GetPrimitiveArrayCritical(env,pending->array,0);

		if(array == NULL)
			exit(-1);

		memcpy(((char*)array)+pending->offset,pending->buffer->data,received);
		(*env)->ReleasePrimitiveArrayCritical(env,pending->array,array,0);
	}

	(*env)->DeleteGlobalRef(env,pending->array);
	pending->buffer->in_use = 0;
	free(pending);
}

static ugnidev_pending *ugnidev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint length)
{
	ugnidev_pending *pending = ugnidev_new_pending(length);
	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	memcpy(pending->buffer->data,((char*)buffer)+offset,length);
	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);

	return pending;
}

static inline void nativeSend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	ugnidev_error_t rc;
	uint32_t ugni_tag;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env, buf, 0);

	if(buffer == NULL)
		exit(-1);

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	rc = UGNIDEV_Send(((char*)buffer)+offset, length, rankDst, ugni_tag);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Send returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Send: rankDst %u, len %u, tag %u, context %u, ugni_tag <0x%x>\n", myRank, rankDst, length, tag, context, ugni_tag);
        #endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

static inline void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context)
{
	ugnidev_error_t rc;
	uint32_t ugni_tag;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env, buf, 0);

	if(buffer == NULL)
		exit(-1);

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	rc = UGNIDEV_Ssend(((char*)buffer)+offset, length, rankDst, ugni_tag);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Ssend returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Ssend: rankDst %u, len %u, tag %u, context %u, ugni_tag <0x%x>\n", myRank, rankDst, length, tag, context, ugni_tag);
        #endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
}

static inline void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;
	uint32_t ugni_tag;

	ugnidev_pending *pending = ugnidev_copy_for_send(env,buf,offset,length);

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	rc = UGNIDEV_Isend(pending->buffer->data, length, rankDst, ugni_tag, &request);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Isend returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Isend: rankDst %u, len %u, tag %u, context %u, ugni_tag <0x%x>\n", myRank, rankDst, length, tag, context, ugni_tag);
        #endif

	ugnidev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_handle,(jlong)request);
}

static inline void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint length, jint rankDst, jint tag, jint context, jobject req)
{
	ugnidev_error_t rc;
	ugnidev_req_t request;
	uint32_t ugni_tag;

	ugnidev_pending *pending = ugnidev_copy_for_send(env,buf,offset,length);

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	rc = UGNIDEV_Issend(pending->buffer->data, length, rankDst, ugni_tag, &request);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Issend returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Issend: rankDst %u, len %u, tag %u, context %u, ugni_tag <0x%x>\n", myRank, rankDst, length, tag, context, ugni_tag);
        #endif

	ugnidev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_handle,(jlong)request);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status)
{
	ugnidev_error_t rc;
	uint32_t ugni_tag, rtag;
	uint32_t ugni_tag_mask = UGNIDEV_TAG_MASK_ALL;
	uint32_t ugni_rank = rankSrc;
	ugnidev_status_t ugni_status;
	
	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	if(tag == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_TAG)
		ugni_tag_mask = UGNIDEV_ANY_TAG_MASK;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_SOURCE)
		ugni_rank = UGNIDEV_ANY_RANK;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	rc = UGNIDEV_Recv(((char*)buffer)+offset, length, ugni_rank, ugni_tag, ugni_tag_mask, &ugni_status);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Recv returned error code %d\n", myRank, rc);
		exit(-1);
	}

	UGNIDEV_GET_TAG(ugni_status.tag, rtag)
	
	#ifdef DEBUG_P2P
	uint32_t rcontext;
	UGNIDEV_GET_CONTEXT(ugni_status.tag, rcontext)
	fprintf(stderr,"Rank %u->UGNIDEV_Recv: rankSrc %u, len %u, tag %u, context %u, ugni_tag <0x%x>, ugni_tag_mask <0x%x>, peer_rank %u, rlen %u, rtag %u, rcontext %u, ugni_rtag <0x%x>\n", myRank, rankSrc, length, tag, context, ugni_tag, ugni_tag_mask, ugni_status.peer_rank, ugni_status.len, rtag, rcontext, ugni_status.tag);
	#endif

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ugni_status.peer_rank);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ugni_status.len);
}

void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	ugnidev_error_t rc;
	uint32_t ugni_tag;
	uint32_t ugni_tag_mask = UGNIDEV_TAG_MASK_ALL;
	uint32_t ugni_rank = rankSrc;
	ugnidev_req_t request;

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	if(tag == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_TAG)
		ugni_tag_mask = UGNIDEV_ANY_TAG_MASK;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_SOURCE)
		ugni_rank = UGNIDEV_ANY_RANK;

	ugnidev_pending *pending = ugnidev_new_pending(length);

	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;

	if(pending->array == NULL)
		exit(-1);

	rc = UGNIDEV_Irecv(pending->buffer->data, length, ugni_rank, ugni_tag, ugni_tag_mask, &request);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Irecv returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Irecv: rankSrc %u, len %u, tag %u, context %u, ugni_tag <0x%x>, ugni_tag_mask <0x%x>\n", myRank, rankSrc, length, tag, context, ugni_tag, ugni_tag_mask);
        #endif

	ugnidev_set_pending(env,req,pending);
	(*env)->SetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_handle,(jlong)request);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	ugnidev_error_t rc;
	uint32_t ugni_tag;
	uint32_t ugni_tag_mask = UGNIDEV_TAG_MASK_ALL;
	uint32_t ugni_rank = rankSrc;
	ugnidev_req_t request;

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	if(tag == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_TAG)
		ugni_tag_mask = UGNIDEV_ANY_TAG_MASK;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_SOURCE)
		ugni_rank = UGNIDEV_ANY_RANK;

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

	if(buffer == NULL)
		exit(-1);

	rc = UGNIDEV_Irecv(buffer, length, ugni_rank, ugni_tag, ugni_tag_mask, &request);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Irecv returned error code %d\n", myRank, rc);
		exit(-1);
	}

	#ifdef DEBUG_P2P
        fprintf(stderr,"Rank %u->UGNIDEV_Irecv: rankSrc %u, len %u, tag %u, context %u, ugni_tag <0x%x>, ugni_tag_mask <0x%x>\n", myRank, rankSrc, length, tag, context, ugni_tag, ugni_tag_mask);
        #endif

	(*env)->SetLongField(env,req,FID_xxdev_ugnidev_UGNIRequest_handle,(jlong)request);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeProbe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	ugnidev_error_t rc;
	ugnidev_status_t ugni_status;
	uint32_t ugni_tag, rtag;
	uint32_t ugni_tag_mask = UGNIDEV_TAG_MASK_ALL;
	uint32_t ugni_rank = rankSrc;

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	if(tag == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_TAG)
		ugni_tag_mask = UGNIDEV_ANY_TAG_MASK;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_SOURCE)
		ugni_rank = UGNIDEV_ANY_RANK;

	rc = UGNIDEV_Probe(ugni_rank, ugni_tag, ugni_tag_mask, &ugni_status);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Probe returned error code %d\n", myRank, rc);
		exit(-1);
	}

	UGNIDEV_GET_TAG(ugni_status.tag, rtag)
	
	#ifdef DEBUG_P2P
	uint32_t rcontext;
	UGNIDEV_GET_CONTEXT(ugni_status.tag, rcontext)
	fprintf(stderr,"Rank %u->UGNIDEV_Probe: rankSrc %u, tag %u, context %u, ugni_tag <0x%x>, ugni_tag_mask <0x%x>, peer_rank %u, rlen %u, rtag %u, rcontext %u, ugni_rtag <0x%x>\n", myRank, rankSrc, tag, context, ugni_tag, ugni_tag_mask, ugni_status.peer_rank, ugni_status.len, rtag, rcontext, ugni_status.tag);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ugni_status.peer_rank);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ugni_status.len);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIprobe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	ugnidev_error_t rc;
	ugnidev_status_t ugni_status;
	uint32_t ugni_tag, rtag;
	uint32_t ugni_tag_mask = UGNIDEV_TAG_MASK_ALL;
	uint32_t ugni_rank = rankSrc;

	UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context);

	if(tag == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_TAG)
		ugni_tag_mask = UGNIDEV_ANY_TAG_MASK;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_ANY_SOURCE)
		ugni_rank = UGNIDEV_ANY_RANK;

	rc = UGNIDEV_Iprobe(ugni_rank, ugni_tag, ugni_tag_mask, &ugni_status);

	if(rc == UGNIDEV_OK)
	{
		UGNIDEV_GET_TAG(ugni_status.tag, rtag)
	
		#ifdef DEBUG_P2P
		uint32_t rcontext;
		UGNIDEV_GET_CONTEXT(ugni_status.tag, rcontext)
		fprintf(stderr,"Rank %u->UGNIDEV_Iprobe: rankSrc %u, tag %u, context %u, ugni_tag <0x%x>, ugni_tag_mask <0x%x>, peer_rank %u, rlen %u, rtag %u, rcontext %u, ugni_rtag <0x%x>\n", myRank, rankSrc, tag, context, ugni_tag, ugni_tag_mask, ugni_status.peer_rank, ugni_status.len, rtag, rcontext, ugni_status.tag);
		#endif

		(*env)->SetIntField(env,status,FID_xxdev_status_rank,ugni_status.peer_rank);
		(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
		(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ugni_status.len);
		return 1;
	}

	if (rc != UGNIDEV_OK_NOT_COMPLETED)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Iprobe returned error code %d\n", myRank, rc);
		exit(-1);
	}

	return 0;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	ugnidev_error_t rc;

	rc = UGNIDEV_Finalize();

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Finalize returned error code %d\n", myRank, rc);
		exit(-1);
	}
	//Workaround
	exit(0);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,rankDst,tag,context);	
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count*sizeof(jint),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count*sizeof(jint),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count*sizeof(jdouble),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count*sizeof(jfloat),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count*sizeof(jlong),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count*sizeof(jshort),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count*sizeof(jboolean),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*sizeof(jchar),rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice
 * Method:    nativeDeviceInit
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice_nativeDeviceInit
  (JNIEnv *env, jclass device)
{
	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_ugnidev_UGNIRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/ugnidev/UGNIRequest"));
	
	/* Field ID cache */
	FID_xxdev_ugnidev_UGNIRequest_handle = (*env)->GetFieldID(env,CL_xxdev_ugnidev_UGNIRequest,"handle","J");
	FID_xxdev_ugnidev_UGNIRequest_pending = (*env)->GetFieldID(env,CL_xxdev_ugnidev_UGNIRequest,"pending","J");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");
}
