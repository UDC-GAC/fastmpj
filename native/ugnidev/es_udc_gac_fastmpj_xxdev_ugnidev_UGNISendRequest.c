#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_ugnidev_UGNISendRequest.h"
#include "xxdev_ugnidev.h"
#include "ugnidev.h"


extern uint32_t myRank;
extern void ugnidev_complete_send(JNIEnv *env, jobject req);

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNISendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNISendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle)
{
	ugnidev_error_t rc;
	ugnidev_req_t ugni_request = (ugnidev_req_t) handle;

	rc = UGNIDEV_Wait(&ugni_request, NULL);

	if(rc != UGNIDEV_OK)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Wait returned error code %d\n", myRank, rc);
		exit(-1);
	}

	ugnidev_complete_send(env,jthis);

	#ifdef DEBUG_P2P
	fprintf(stderr,"Rank %u->UGNIDEV_Wait: done\n", myRank);
	#endif
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_ugnidev_UGNISendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_ugnidev_UGNISendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle)
{
	ugnidev_error_t rc;
	ugnidev_req_t ugni_request = (ugnidev_req_t) handle;
	
	rc = UGNIDEV_Test(&ugni_request, NULL);

	if(rc == UGNIDEV_OK)
	{
		#ifdef DEBUG_P2P
		fprintf(stderr,"Rank %u->UGNIDEV_Test: done\n", myRank);
		#endif
		ugnidev_complete_send(env,jthis);
		return 1;
	}

	if (rc != UGNIDEV_OK_NOT_COMPLETED)
	{
		fprintf(stderr, "Rank %u->UGNIDEV_Test returned error code %d\n", myRank, rc);
		exit(-1);
	}

	return 0;
}
