#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include <psm.h>
#include <psm_mq.h>
#include "es_udc_gac_fastmpj_xxdev_psmdev_PSMSendRequest.h"
#include "xxdev_psmdev_const.h"

extern int rank;

/* Defined in es_udc_gac_fastmpj_xxdev_psmdev_PSMDevice.c */
extern void nativeFinalize();
extern void psmdev_complete_send(JNIEnv *env, jobject req);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMSendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMSendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request = (psm_mq_req_t) handle;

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

	psmdev_complete_send(env,jthis);

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIwait: psm_mq_wait() done\n",rank);
	#endif
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_psmdev_PSMSendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_psmdev_PSMSendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	psm_error_t err;
	psm_mq_status_t psm_status;
	psm_mq_req_t psm_request = (psm_mq_req_t) handle;

	err = psm_mq_test(&psm_request, &psm_status);

	if(err != PSM_OK)
		return 0;

	if(psm_status.error_code != PSM_OK)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in psm_mq_test(): returned something other than PSM_OK (psm_status.error_code %d: %s)\n",rank,psm_status.error_code,psm_error_get_string(psm_status.error_code));
		nativeFinalize();
		exit(-1);
	}

	psmdev_complete_send(env,jthis);

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeItest: psm_mq_test() done\n",rank);
	#endif

	return 1;
}
