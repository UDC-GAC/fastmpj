#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest.h"
#include "es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice.h"
#include <ibvx.h>
#include <stdlib.h>
#include <stdio.h>

/* Defined in es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
extern void ibvdev_complete_recv(JNIEnv *env, jobject req);
extern void ibvdev_throw_truncated(JNIEnv *env, const ibv_status_t *status);
/* Defined in es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice.c */
extern void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status);
extern void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req, int fast);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/ibvdev/IBVRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	/* The Java request goes on to wait for this receive, so it cannot be left completed from here */
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req,0);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	ibv_request_t ibv_request = (ibv_request_t) handle;
	ibv_status_t ibv_status;

	if(IBV_Wait(&ibv_request,&ibv_status) == -1)
		exit(-1);

	ibvdev_complete_recv(env,jthis);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes); 

	if(ibv_status.msg_bytes > ibv_status.bytes)
		ibvdev_throw_truncated(env,&ibv_status);
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	ibv_request_t ibv_request = (ibv_request_t) handle;
	ibv_status_t ibv_status;
	int rc = 0;

	if((rc=IBV_Test(&ibv_request,&ibv_status)) == -1)
		exit(-1);

	if(rc == 0)
		return rc;

	ibvdev_complete_recv(env,jthis);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ibv_status.rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,ibv_status.tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,ibv_status.bytes); 
	return rc;
}
