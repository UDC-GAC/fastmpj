#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include <psm.h>
#include <psm_mq.h>
#include "es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest.h"
#include "xxdev_psmdev_const.h"

/* Defined in es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
extern int rank;

/* Defined in es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice.c */
extern void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status);
extern void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req);
extern void nativeFinalize();
extern void psmdev_complete_recv(JNIEnv *env, jobject req, size_t received);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/psmdev/PSMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request = (psm_mq_req_t) handle;
	int rankSrc,tag;

	err = psm_mq_wait(&psm_request, &psm_status);

	if(err != PSM_OK) 
	{
		fprintf(stderr,"Rank %d->nativeIwait: Error in psm_mq_wait(): %s\n",rank,psm_error_get_string(err));
		nativeFinalize();
		exit(-1);
	}

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeIwait: Error in psm_mq_wait(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	PSMDEV_GET_TAG(psm_status.msg_tag,tag)
	PSMDEV_GET_SRC_RANK(psm_status.msg_tag,rankSrc)

	psmdev_complete_recv(env,jthis,psm_status.nbytes);

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIwait: psm_mq_wait() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,psm_status.nbytes);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,psm_status.nbytes);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request = (psm_mq_req_t) handle;
	int rankSrc,tag;

	err = psm_mq_test(&psm_request, &psm_status);

	if(err != PSM_OK)
		return 0;

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in psm_mq_test(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	PSMDEV_GET_TAG(psm_status.msg_tag,tag)
	PSMDEV_GET_SRC_RANK(psm_status.msg_tag,rankSrc)

	psmdev_complete_recv(env,jthis,psm_status.nbytes);

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeItest: psm_mq_test() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,psm_status.nbytes);
	#endif

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,psm_status.nbytes);
	return 1;
}
