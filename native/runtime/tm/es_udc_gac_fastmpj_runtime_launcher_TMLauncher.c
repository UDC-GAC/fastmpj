#include <jni.h>
#include "es_udc_gac_fastmpj_runtime_launcher_TMLauncher.h"
#include <stdlib.h>
#include <stdio.h>
#include <tm.h>

static JavaVM *jvm;
static tm_event_t *tm_events = NULL;
static tm_task_id *tm_task_ids = NULL;
static int events_size;
static char **environ = NULL;
static char **argv = NULL;
static int argc = 0;

/* String */
jmethodID MID_String_getBytes;

jclass CL_runtime_launcher_TMLauncher;
jfieldID FID_runtime_launcher_TMLauncher_argc;
jfieldID FID_runtime_launcher_TMLauncher_argv;
jfieldID FID_runtime_launcher_TMLauncher_env;
jfieldID FID_runtime_launcher_TMLauncher_lastPolled;

char* GetStringNative(JNIEnv *env, jstring jstr);

/* The exception is raised when the native method returns to Java, so the caller must return without making more JNI calls. */
static void ThrowByName(JNIEnv *env, const char *name, const char *msg)
{
	jclass cls = (*env)->FindClass(env, name);

	/* A failed FindClass has already thrown NoClassDefFoundError */
	if (cls != NULL)
	{
		(*env)->ThrowNew(env, cls, msg);
		(*env)->DeleteLocalRef(env, cls);
	}
}


JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
	JNIEnv *env;
	jclass cls;

	jvm = vm; /* cache the JavaVM pointer */

  	if (JNI_OK!=(*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_2))
		return JNI_ERR; /* JNI version not supported */

	cls = (*env)->FindClass(env,"java/lang/String");

	if (cls == NULL)
		return JNI_ERR;

	MID_String_getBytes = (*env)->GetMethodID(env, cls, "getBytes", "()[B");

	if (MID_String_getBytes == NULL)
		return JNI_ERR;

	(*env)->DeleteLocalRef(env, cls);

	cls = (*env)->FindClass(env,"es/udc/gac/fastmpj/runtime/launcher/TMLauncher");

	if (cls == NULL)
		return JNI_ERR;

  	CL_runtime_launcher_TMLauncher = (*env)->NewWeakGlobalRef(env, cls);

	if (CL_runtime_launcher_TMLauncher == NULL)
		return JNI_ERR;

	(*env)->DeleteLocalRef(env, cls);

	FID_runtime_launcher_TMLauncher_lastPolled = (*env)->GetFieldID(env,CL_runtime_launcher_TMLauncher,"lastPolled","I");

	if (FID_runtime_launcher_TMLauncher_lastPolled == NULL)
		return JNI_ERR;

	FID_runtime_launcher_TMLauncher_argc = (*env)->GetFieldID(env,CL_runtime_launcher_TMLauncher,"argc","I");

	if (FID_runtime_launcher_TMLauncher_argc == NULL)
		return JNI_ERR;

	FID_runtime_launcher_TMLauncher_argv = (*env)->GetFieldID(env,CL_runtime_launcher_TMLauncher,"argv","[Ljava/lang/String;");

	if (FID_runtime_launcher_TMLauncher_argv == NULL)
		return JNI_ERR;

	FID_runtime_launcher_TMLauncher_env = (*env)->GetFieldID(env,CL_runtime_launcher_TMLauncher,"env","[Ljava/lang/String;");

	if (FID_runtime_launcher_TMLauncher_env == NULL)
		return JNI_ERR;

	return JNI_VERSION_1_2;
}


JNIEXPORT void JNICALL JNI_OnUnload(JavaVM *jvm, void *reserved)
{
	JNIEnv *env;

	if ((*jvm)->GetEnv(jvm, (void **)&env, JNI_VERSION_1_2))
		return;

	(*env)->DeleteWeakGlobalRef(env, CL_runtime_launcher_TMLauncher);
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_launcher_TMLauncher
 * Method:    TM_Init
 * Signature: (I)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_runtime_launcher_TMLauncher_TM_1Init
  (JNIEnv *env, jobject this, jint ndaemons)
{
	struct tm_roots tm_root;
	int err, i;
	
	/* Initialize TM */
	err = tm_init(NULL, &tm_root);

	if(err != TM_SUCCESS)
		return err;

	/* Allocate TM events and TM tasks IDs to use for tm_spawn() */
	tm_events = malloc(sizeof(tm_event_t) * ndaemons);
	if (NULL == tm_events)
		return -1;

	events_size = ndaemons;

	tm_task_ids = malloc(sizeof(tm_task_id) * ndaemons);
	if (NULL == tm_task_ids)
		return -1;

	argc = (*env)->GetIntField(env, this, FID_runtime_launcher_TMLauncher_argc);

	jobjectArray str_arr = (*env)->GetObjectField(env, this, FID_runtime_launcher_TMLauncher_argv);
	jsize argv_len = (*env)->GetArrayLength(env, str_arr);

	argv =(char**)malloc(sizeof(char*)*argv_len);
	if (NULL == argv)
		return -1;

	for(i=0;i<argv_len;i++)
	{
		jstring str = (*env)->GetObjectArrayElement(env, str_arr, i);
		argv[i] = GetStringNative(env, str);

		/* On failure the Java side gets the error code, or the exception that is still pending (out of memory) */
		if (NULL == argv[i])
			return -1;
	}

	str_arr = (*env)->GetObjectField(env, this, FID_runtime_launcher_TMLauncher_env);
	jsize env_len = (*env)->GetArrayLength(env, str_arr)+1; //NULL-terminated

	environ =(char**)malloc(sizeof(char*)*env_len);
	if (NULL == environ)
		return -1;

	for(i=0;i<env_len-1;i++)
	{
		jstring str = (*env)->GetObjectArrayElement(env, str_arr, i);
		environ[i] = GetStringNative(env, str);

		if (NULL == environ[i])
			return -1;
	}
	environ[env_len-1] = NULL;

	return 0;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_launcher_TMLauncher
 * Method:    TM_Spawn
 * Signature: (ILjava/lang/String;Ljava/lang/String;II)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_runtime_launcher_TMLauncher_TM_1Spawn
  (JNIEnv *jenv, jobject this, jint nodeid, jint nlaunched)
{
	int rc = tm_spawn(argc, argv, environ, nodeid, tm_task_ids + nlaunched, tm_events + nlaunched);

        if (rc != TM_SUCCESS)
		return rc;

	return 0;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_launcher_TMLauncher
 * Method:    TM_Poll
 * Signature: ()I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_runtime_launcher_TMLauncher_TM_1Poll
  (JNIEnv *env, jobject this)
{
	int rc, i;
	int local_err;
	tm_event_t event;

	/* TM poll for one spawn */
        rc = tm_poll(TM_NULL_EVENT, &event, 1, &local_err);
        
	if (TM_SUCCESS != rc)
		return rc;

	for(i=0;i<events_size;i++)
	{
		if(event == tm_events[i])
		{
			(*env)->SetIntField(env, this, FID_runtime_launcher_TMLauncher_lastPolled, i);
			break;
		}
	}

        if (TM_SUCCESS != local_err)
		return local_err;

	return 0;
}

/*
 * Class:     es_udc_gac_fastmpj_runtime_launcher_TMLauncher
 * Method:    TM_Finalize
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_runtime_launcher_TMLauncher_TM_1Finalize
  (JNIEnv *env, jobject this)
{
	tm_finalize();
}

char* GetStringNative(JNIEnv *env, jstring jstr)
{
	jbyteArray bytes = 0;
	char *result = NULL;

	if ((*env)->EnsureLocalCapacity(env, 2) < 0)
		return NULL; /* out of memory error */

	bytes = (*env)->CallObjectMethod(env, jstr, MID_String_getBytes);
	
	if ((*env)->ExceptionOccurred(env))
	{
		(*env)->ExceptionDescribe(env);
		return NULL;
	}

	jint len = (*env)->GetArrayLength(env, bytes);
	result = (char *)malloc(len + 1);

	if (result == NULL)
	{
		ThrowByName(env, "java/lang/OutOfMemoryError", "TMLauncher: cannot copy a Java string for tm_spawn");
		(*env)->DeleteLocalRef(env, bytes);
		return NULL;
	}

	(*env)->GetByteArrayRegion(env, bytes, 0, len, (jbyte *)result);
	result[len] = '\0'; /* NULL-terminate */

	(*env)->DeleteLocalRef(env, bytes);

	return result;
}

