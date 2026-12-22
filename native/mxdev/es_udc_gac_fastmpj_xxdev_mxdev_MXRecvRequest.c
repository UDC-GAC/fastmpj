#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include "myriexpress.h"
#include "xxdev_mxdev_const.h"
#include "es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest.h"

/* Defined in es_udc_gac_fastmpj_xxdev_mxdev_MXDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
extern mx_endpoint_t endpoint;
extern int rank;

/* Defined in es_udc_gac_fastmpj_xxdev_mxdev_MXDevice.c */
extern void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status);
extern void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req);
extern void nativeFinalize();
extern void mxdev_complete_recv(JNIEnv *env, jobject req, size_t received);
extern void mxdev_throw_truncated(JNIEnv *env, int rankSrc, int tag, const mx_status_t *statusMX);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxdev/MXRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_request_t requestHandle = (mx_request_t) handle;
	uint32_t result;
	int rankSrc,tag;
	int truncated = 0;

	do
	{
		rc = mx_test(endpoint, &requestHandle, &statusMX, &result);

	    if(rc != MX_SUCCESS) 
		{
			fprintf(stderr,"Rank %d->nativeIwait: Error in mx_test(): %s\n",rank,mx_strerror(rc));
			nativeFinalize();
			exit(-1);
		}

	    if(result && statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
		{
			fprintf(stderr,"Rank %d->nativeIwait: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
			nativeFinalize();
			exit(-1);
		}
    } while(!result);

	truncated = MX_IS_TRUNCATED(statusMX);

	MX_GET_SRC(statusMX.match_info,rankSrc)
	MX_GET_TAG(statusMX.match_info,tag)

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeIwait: mx_test() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,statusMX.xfer_length);
	#endif

	mxdev_complete_recv(env,jthis,statusMX.xfer_length);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,statusMX.xfer_length);

	if(truncated)
		mxdev_throw_truncated(env,rankSrc,tag,&statusMX);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxdev_MXRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	mx_return_t rc;
	mx_status_t statusMX;
	mx_request_t requestHandle = (mx_request_t) handle;
	uint32_t result;
	int rankSrc,tag;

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

	if(result == 0)
		return 0;

	if(statusMX.code != MX_STATUS_SUCCESS && statusMX.code != MX_STATUS_TRUNCATED)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in mx_test(): returned something other than MX_STATUS_SUCCESS (status.code %d: %s)\n",rank,statusMX.code,mx_strstatus(statusMX.code));
                nativeFinalize();
                exit(-1);
	}

	MX_GET_SRC(statusMX.match_info,rankSrc)
	MX_GET_TAG(statusMX.match_info,tag)

	#ifdef DEBUG2
	fprintf(stderr,"Rank %d->nativeItest: mx_test() done with rankSrc %d tag %d size %d bytes\n",rank,rankSrc,tag,statusMX.xfer_length);
	#endif

	mxdev_complete_recv(env,jthis,statusMX.xfer_length);
	(*env)->SetIntField(env,status,FID_xxdev_status_rank,rankSrc);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,tag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,statusMX.xfer_length);

	/* The test has consumed the request, so the exception is raised here: the caller must not wait for it again */
	if(MX_IS_TRUNCATED(statusMX))
		mxdev_throw_truncated(env,rankSrc,tag,&statusMX);

	return 1;
}
