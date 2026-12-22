#include <stdio.h>
#include <stdlib.h>
#include <jni.h>
#include <stdint.h>
#include "es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest.h"
#include "xxdev_mxmdev_const.h"
#include "xxdev_mxmdev_req.h"

extern jfieldID FID_xxdev_mxmdev_MXMRequest_handle;
/* Defined in es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
extern int rank;
extern mxmdev_recv_req_list mxm_recv_reqs;

/* Defined in es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.c */
extern void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status);
extern void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req);
extern void nativeFinalize();
extern void mxmdev_complete_recv(JNIEnv *env, jobject req, size_t received);
/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mxmdev/MXMRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	mxmdev_recv_req_t *req = (mxmdev_recv_req_t *) handle;
	int rtag;

	#ifdef DEBUG3
	fprintf(stderr,"Rank %d->nativeIwait: req 0x%x\n",rank,req);
	fflush(NULL);
	#endif

	/* wait for request completion */
	mxmdev_wait(&req->recv_request.base);

	if(req->recv_request.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %d->nativeIwait: Error in mxm_req_wait(): returned something other than MXM_OK (error %d: %s)\n",rank,req->recv_request.base.error,mxm_error_string(req->recv_request.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	int rlength, rcontext, rsrc;
	uint32_t mq_rtag = MXMDEV_MQ_TAG_NONE;

	rsrc 	= req->recv_request.completion.sender_imm;
	rlength	= req->recv_request.completion.actual_len;

	mq_rtag	= req->recv_request.completion.sender_tag;
	MXMDEV_GET_TAG(mq_rtag, rtag)
	MXMDEV_GET_CONTEXT(mq_rtag, rcontext)

	fprintf(stderr,"Rank %d->nativeIwait: mxm_req_wait() done with req 0x%x rankSrc %d, rankDest %d, rlength %d bytes, rtag %d, rcontext %d, mq_rtag <0x%x>\n",rank,req,rsrc,rank,rlength,rtag,rcontext,mq_rtag);
	#endif

	mxmdev_complete_recv(env,jthis,req->recv_request.completion.actual_len);
	PutRecvRequestEntry(&mxm_recv_reqs, req);

	MXMDEV_GET_TAG(req->recv_request.completion.sender_tag, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,req->recv_request.completion.sender_imm);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,req->recv_request.completion.actual_len);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mxmdev_MXMRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle) 
{
	mxmdev_recv_req_t *req = (mxmdev_recv_req_t *) handle;
	int rtag;
	int rc;

	mxmdev_make_progress();

	rc = mxm_req_test(&(req->recv_request.base));

	if(rc == 0)
		return 0;

	if(req->recv_request.base.error != MXM_OK)
	{
		fprintf(stderr,"Rank %d->nativeItest: Error in mxm_req_test(): returned something other than MXM_OK (error %d: %s)\n",rank,req->recv_request.base.error,mxm_error_string(req->recv_request.base.error));
		nativeFinalize();
		exit(-1);
	}

	#ifdef DEBUG3
	int rlength, rcontext, rsrc;
	uint32_t mq_rtag = MXMDEV_MQ_TAG_NONE;

	rsrc 	= req->recv_request.completion.sender_imm;
	rlength	= req->recv_request.completion.actual_len;

	mq_rtag	= req->recv_request.completion.sender_tag;
	MXMDEV_GET_TAG(mq_rtag, rtag)
	MXMDEV_GET_CONTEXT(mq_rtag, rcontext)

	fprintf(stderr,"Rank %d->nativeItest: mxm_req_test() done with req 0x%x rankSrc %d, rankDest %d, rlength %d bytes, rtag %d, rcontext %d, mq_rtag <0x%x>\n",rank,req,rsrc,rank,rlength,rtag,rcontext,mq_rtag);
	#endif

	mxmdev_complete_recv(env,jthis,req->recv_request.completion.actual_len);
	PutRecvRequestEntry(&mxm_recv_reqs, req);

	MXMDEV_GET_TAG(req->recv_request.completion.sender_tag, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,req->recv_request.completion.sender_imm);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,req->recv_request.completion.actual_len);
	return 1;
}
