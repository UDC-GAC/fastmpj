#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include "es_udc_gac_fastmpj_xxdev_mxmdev_MXMSendRequest.h"
#include "xxdev_mxmdev_const.h"
#include "xxdev_mxmdev_req.h"

/* Defined in es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.c */
extern jfieldID FID_xxdev_mxmdev_MXMRequest_handle;
extern int rank;
extern mxmdev_send_req_list mxm_send_reqs;

/* Defined in es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.c */
extern void nativeFinalize();
extern void mxmdev_complete_send(JNIEnv *env, jobject req);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMSendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMSendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	mxmdev_send_req_t *req = (mxmdev_send_req_t *) handle;

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIwait: req 0x%x\n",rank,req);
	fflush(NULL);
	#endif
	
	/* wait for request completion */
	mxmdev_wait(&req->send_request.base);

	if(req->send_request.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %d->nativeIwait: Error in mxm_req_wait(): returned something other than MXM_OK (error %d: %s)\n",rank,req->send_request.base.error,mxm_error_string(req->send_request.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIwait: mxm_req_wait() done, req 0x%x\n",rank,req);
	#endif

	mxmdev_complete_send(env,jthis);
	PutSendRequestEntry(&mxm_send_reqs, req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMSendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMSendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	mxmdev_send_req_t *req = (mxmdev_send_req_t *) handle;
	int rc;

	mxmdev_make_progress();

	rc = mxm_req_test(&(req->send_request.base));

	if(rc == 0)
		return 0;

	if(req->send_request.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in mxm_req_test(): returned something other than MXM_OK (error %d: %s)\n",rank,req->send_request.base.error,mxm_error_string(req->send_request.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeItest: mxm_req_test() done, req 0x%x\n",rank,req);
	#endif

	mxmdev_complete_send(env,jthis);
	PutSendRequestEntry(&mxm_send_reqs, req);

	return 1;
}
