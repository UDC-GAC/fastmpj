#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.h"

/* Defined in es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.c */
extern int mpidev_failed(JNIEnv *env, int rc, const char *call);
extern int mpidev_source_of(JNIEnv *env, jobject request, int comm_rank);
extern void mpidev_complete_send(JNIEnv *env, jobject request);
extern void mpidev_complete_recv(JNIEnv *env, jobject request, jint received);

//#define DEBUG		/* Point-to-point communication info */

/* The tag of MPI is the tag of the device layer: the contexts are communicators of MPI, not bits of the tag */
#define MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)	\
{							\
	mpi_tag = (tag);				\
}

#define MPIDEV_GET_TAG(mpi_tag, tag)      		\
{                                              		\
	tag = (int) (mpi_tag);				\
}
