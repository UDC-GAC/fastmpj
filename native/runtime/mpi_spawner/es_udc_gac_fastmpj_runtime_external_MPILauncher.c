#include <jni.h>
#include "es_udc_gac_fastmpj_runtime_external_MPILauncher.h"
#include <stdlib.h>
#include <stdio.h>
#include <mpi.h>

#define HOSTNAME_LEN 32

static JavaVM *jvm;

jmethodID MID_List_add;

typedef struct
{
        char hostname[HOSTNAME_LEN];
} peer_info_t;

int nprocs;
int rank;
peer_info_t *peer_info;
peer_info_t my_info;


jstring GetStringJava(JNIEnv *env, const char *str)
{
	jstring new_string = (*env)->NewStringUTF(env, str);
	return new_string;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) 
{
	JNIEnv *env;
	jclass cls;

	jvm = vm; /* cache the JavaVM pointer */

  	if (JNI_OK!=(*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_2))
		return JNI_ERR; /* JNI version not supported */

	cls = (*env)->FindClass(env,"java/util/List");

	if (cls == NULL)
		return JNI_ERR;

	MID_List_add = (*env)->GetMethodID(env, cls, "add", "(Ljava/lang/Object;)Z");

	if (MID_List_add == NULL)
		return JNI_ERR;

	(*env)->DeleteLocalRef(env, cls);

	return JNI_VERSION_1_2;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_external_MPILauncher
 * Method:    MPI_Init
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_runtime_external_MPILauncher_MPI_1Init
  (JNIEnv *env, jobject this)
{
	int argc;
	char **argv;
	int flag = 0;

	MPI_Initialized(&flag);

	if (!flag)
	        MPI_Init(&argc, &argv);
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_external_MPILauncher
 * Method:    MPI_Finalize
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_runtime_external_MPILauncher_MPI_1Finalize
  (JNIEnv *env, jobject this)
{
	int flag = 0;
 
	MPI_Finalized(&flag);

	if (!flag)
		MPI_Finalize();
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_external_MPILauncher
 * Method:    MPI_Get_Rank
 * Signature: ()I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_runtime_external_MPILauncher_MPI_1Get_1Rank
  (JNIEnv *env, jobject this)
{
        MPI_Comm_rank(MPI_COMM_WORLD, &rank);
	return rank;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_external_MPILauncher
 * Method:    MPI_Get_Nprocs
 * Signature: ()I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_runtime_external_MPILauncher_MPI_1Get_1Nprocs
  (JNIEnv *env, jobject this)
{
	MPI_Comm_size(MPI_COMM_WORLD, &nprocs);
	return nprocs;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_external_MPILauncher
 * Method:    MPI_Get_Hostfile
 * Signature: (Ljava/util/List;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_runtime_external_MPILauncher_MPI_1Get_1Hostfile
  (JNIEnv *env, jobject this, jobject machinesFile)
{
	int i, length;
	jstring name;

        MPI_Get_processor_name(my_info.hostname, &length);

        MPI_Datatype hostname_type;
        MPI_Datatype types[1] = { MPI_CHAR };
        int blocklen[1] = { HOSTNAME_LEN };
        MPI_Aint disp[1];
        MPI_Aint start_addr,hostname_addr;
        MPI_Get_address(&my_info, &start_addr);
        MPI_Get_address(&(my_info.hostname[0]), &hostname_addr);
        disp[0] = hostname_addr - start_addr;

        MPI_Type_create_struct(1, blocklen, disp, types, &hostname_type);
        MPI_Type_commit(&hostname_type);

        peer_info = (peer_info_t*)malloc(nprocs*sizeof(peer_info_t));

	if(peer_info == NULL)
	{
		fprintf(stderr, "Rank %d: malloc for peer_info failed\n",rank);
		exit(-1);
	}

	/*
	* Gather up all of the remote hostname's
	* This also acts as a barrier to get all of the ranks to sync up.
	*/
        MPI_Allgather(&my_info, 1, hostname_type, peer_info, 1, hostname_type, MPI_COMM_WORLD);

	for(i=0;i<nprocs;i++)
	{
		name = GetStringJava(env, &(peer_info[i].hostname[0]));
		(*env)->CallObjectMethod(env, machinesFile, MID_List_add, name);
	}

	free(peer_info);
}

