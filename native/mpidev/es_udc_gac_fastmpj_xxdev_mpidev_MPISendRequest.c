#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPISendRequest.h"
#include "xxdev_mpidev_const.h"
#include <mpi.h>
#include <stdlib.h>

extern int rank;

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPISendRequest
 * Method:    nativeIwait
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPISendRequest_nativeIwait
  (JNIEnv *env, jobject jthis, jlong handle)
{
	MPI_Request requestHandle;

	requestHandle = (MPI_Request) handle;
	int rc = MPI_Wait(&requestHandle, MPI_STATUS_IGNORE);

	mpidev_complete_send(env, jthis);
	mpidev_failed(env, rc, "MPI_Wait");
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPISendRequest
 * Method:    nativeItest
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPISendRequest_nativeItest
  (JNIEnv *env, jobject jthis, jlong handle)
{
	MPI_Request requestHandle;
	int flag=0;

	requestHandle = (MPI_Request) handle;
	int rc = MPI_Test(&requestHandle, &flag, MPI_STATUS_IGNORE);

	if(rc != MPI_SUCCESS)
	{
		mpidev_complete_send(env, jthis);
		mpidev_failed(env, rc, "MPI_Test");
		return 0;
	}

	if(flag == 0)
		return 0;

	mpidev_complete_send(env, jthis);
	return 1;
}
