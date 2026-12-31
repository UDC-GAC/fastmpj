#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest.h"
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.h"
#include "xxdev_mpidev_const.h"
#include <mpi.h>
#include <stdlib.h>

/* Defined in es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.c */
extern jfieldID FID_xxdev_status_rank;
extern jfieldID FID_xxdev_status_tag;
extern jfieldID FID_xxdev_status_bytes;
extern int MPI_BYTE_SIZE;
extern int rank;

/* Defined in es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.c */
extern void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint datatypeSize, jint rankSrc, jint tag, jint context, jobject status);
extern void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint datatypeSize, jint rankSrc, jint tag, jint context, jobject req);

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest
 * Method:    nativeRequestIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeRequestIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest
 * Method:    nativeRequestRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeRequestRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest
 * Method:    nativeIwait
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	MPI_Request requestHandle;
	MPI_Status statusMPI;
	int count;
	int rtag;

	requestHandle =  (MPI_Request) handle;

	int rc = MPI_Wait(&requestHandle, &statusMPI);

	if(rc != MPI_SUCCESS)
	{
		mpidev_complete_recv(env, jthis, 0);
		mpidev_failed(env, rc, "MPI_Wait");
		return;
	}

	MPIDEV_GET_TAG(statusMPI.MPI_TAG, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,mpidev_source_of(env, jthis, statusMPI.MPI_SOURCE));
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	/* In bytes: a message that did not fit may have filled a part of an element (see nativeIrecv) */
	MPI_Get_count(&statusMPI, MPI_BYTE, &count);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,count);
	mpidev_complete_recv(env, jthis, count);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeIwait: MPI_Wait() done with rankSrc %d rtag %d count %d (mpi_tag %u<0x%x>)\n",rank,statusMPI.MPI_SOURCE,rtag,count,statusMPI.MPI_TAG,statusMPI.MPI_TAG);
	#endif
}	

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest
 * Method:    nativeItest
 * Signature: (Les/udc/gac/fastmpj/xxdev/Status;J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeItest
  (JNIEnv *env, jobject jthis, jobject status, jlong handle)
{
	MPI_Request requestHandle;
	MPI_Status statusMPI;
	int flag=0;
	int count;
	int rtag;

	requestHandle = (MPI_Request) handle;

	int rc = MPI_Test(&requestHandle, &flag, &statusMPI);

	if(rc != MPI_SUCCESS)
	{
		mpidev_complete_recv(env, jthis, 0);
		mpidev_failed(env, rc, "MPI_Test");
		return 0;
	}

	if(flag == 0)
		return 0;

	MPIDEV_GET_TAG(statusMPI.MPI_TAG, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,mpidev_source_of(env, jthis, statusMPI.MPI_SOURCE));
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	/* In bytes: a message that did not fit may have filled a part of an element (see nativeIrecv) */
	MPI_Get_count(&statusMPI, MPI_BYTE, &count);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,count);
	mpidev_complete_recv(env, jthis, count);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeItest: MPI_Test() done with rankSrc %d rtag %d count %d (mpi_tag %u<0x%x>)\n",rank,statusMPI.MPI_SOURCE,rtag,count,statusMPI.MPI_TAG,statusMPI.MPI_TAG);
	#endif

	return 1;
}
