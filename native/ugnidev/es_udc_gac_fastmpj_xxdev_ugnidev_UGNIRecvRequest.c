#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest.h"
#include "es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice.h"
#include "xxdev_ugnidev.h"
#include "ugnidev.h"


extern uint32_t myRank;
extern void ugnidev_complete_recv(JNIEnv *env, jobject req, size_t received);

/* Defined in es_udc_gac_fastmpj_xxdev_ugnidev_UGNIDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ugnidev/UGNIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	ugnidev_error_t rc;
	uint32_t rtag;
	ugnidev_status_t ugni_status;
	ugnidev_req_t ugni_request = (ugnidev_req_t) handle;

	rc = UGNIDEV_Wait(&ugni_request, &ugni_status);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Wait returned error code %d\n", myRank, rc);
		exit(-1);
	}

	UGNIDEV_GET_TAG(ugni_status.tag, rtag)
	
	#ifdef DEBUG_P2P
	uint32_t rcontext;
	UGNIDEV_GET_CONTEXT(ugni_status.tag, rcontext)
 	fprintf(stderr,"Rank %u->UGNIDEV_Wait: peer_rank %u, rlen %u, rtag %u, rcontext %u, ugni_rtag <0x%x>\n", myRank, ugni_status.peer_rank, ugni_status.len, rtag, rcontext, ugni_status.tag);
	#endif

	ugnidev_complete_recv(env,jthis,ugni_status.len);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ugni_status.peer_rank);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ugni_status.len); 
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNIRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	ugnidev_error_t rc;
	uint32_t rtag;
	ugnidev_status_t ugni_status;
	ugnidev_req_t ugni_request = (ugnidev_req_t) handle;
	
	rc = UGNIDEV_Test(&ugni_request, &ugni_status);

	if(rc == UGNIDEV_OK)
	{
		UGNIDEV_GET_TAG(ugni_status.tag, rtag)
	
		#ifdef DEBUG_P2P
		uint32_t rcontext;
		UGNIDEV_GET_CONTEXT(ugni_status.tag, rcontext)
 		fprintf(stderr,"Rank %u->UGNIDEV_Test: peer_rank %u, rlen %u, rtag %u, rcontext %u, ugni_rtag <0x%x>\n", myRank, ugni_status.peer_rank, ugni_status.len, rtag, rcontext, ugni_status.tag);
		#endif

		ugnidev_complete_recv(env,jthis,ugni_status.len);
		(*env)->SetIntField(env,status,FID_xxdev_status_rank,ugni_status.peer_rank);
		(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
		(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ugni_status.len);
		return 1;
	}

	if (rc != UGNIDEV_OK_NOT_COMPLETED)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Test returned error code %d\n", myRank, rc);
		exit(-1);
	}

	return 0;
}
