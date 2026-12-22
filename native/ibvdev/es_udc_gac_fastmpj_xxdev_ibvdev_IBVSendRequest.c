#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_ibvdev_IBVSendRequest.h"
#include <ibvx.h>
#include <stdlib.h>
#include <stdio.h>

/* Defined in es_udc_gac_fastmpj_xxdev_ibvdev_IBVDevice.c */
extern void ibvdev_complete_send(JNIEnv *env, jobject req);

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVSendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVSendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle)
{
	ibv_request_t ibv_request = (ibv_request_t) handle;

	if(IBV_Wait(&ibv_request,NULL) == -1)
		exit(-1);

	ibvdev_complete_send(env,jthis);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ibvdev_IBVSendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ibvdev_IBVSendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle)
{
	ibv_request_t ibv_request = (ibv_request_t) handle;
	int rc = 0;
	
	if((rc=IBV_Test(&ibv_request,NULL)) == -1)
		exit(-1);

	if(rc == 1)
		ibvdev_complete_send(env,jthis);

	return rc;
}
