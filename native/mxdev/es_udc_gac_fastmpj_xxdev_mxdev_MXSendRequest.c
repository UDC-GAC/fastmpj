#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include "myriexpress.h"
#include "xxdev_mxdev_const.h"
#include "es_udc_gac_fastmpj_xxdev_mxdev_MXSendRequest.h"

extern mx_endpoint_t endpoint;
extern int rank;

/* Defined in es_udc_gac_fastmpj_xxdev_mxdev_MXDevice.c */
extern void nativeFinalize();
extern void mxdev_complete_send(JNIEnv *env, jobject req);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXSendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXSendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_request_t requestHandle = (mx_request_t) handle;
	uint32_t result;

	do
	{
		rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	        if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeIwait: Error in mx_test(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

	        /* A send to the process itself gets the truncation of the receive, which is an error of the receiver and not of the sender */
	        if(result && statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeIwait: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
    	} while(!result);

	mxdev_complete_send(env,jthis);

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIwait: mx_test() done\n",rank);
	#endif
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXSendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXSendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle) 
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_request_t requestHandle = (mx_request_t) handle;
	uint32_t result;

	rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	if(rc != MX_SUCCESS)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in mx_test(): %s\n",rank,mx_strerror(rc));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeItest: mx_test() done with result %d\n",rank,result);
	#endif

	if(result)
	{
		if(statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeItest: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
	                nativeFinalize();
                	exit(-1);
		}
		mxdev_complete_send(env,jthis);
		return 1;
	}
	return 0;
}
