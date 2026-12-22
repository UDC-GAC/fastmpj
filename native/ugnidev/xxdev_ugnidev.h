
#ifndef _UGNIDEV_CONST_H
#define _UGNIDEV_CONST_H


//#define DEBUG_P2P	/* Point-to-point communication info */


void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject status);
void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint length, jint rankSrc, jint tag, jint context, jobject req);

/*
 *	ugni_tag: uint32_t tag
 *
 *	CONTEXT (16 bits) | TAG (16 bits) 
 */
#define UGNIDEV_ANY_TAG_MASK		0xFFFF0000U

#define UGNIDEV_TAG_BITS		0x0000FFFFU
#define UGNIDEV_CONTEXT_BITS		0xFFFF0000U
#define UGNIDEV_TAG_SHIFT_BITS		16

#define UGNIDEV_SET_UGNIDEV_TAG(ugni_tag, tag, context)		\
{								\
        ugni_tag = context;					\
        ugni_tag = ugni_tag << UGNIDEV_TAG_SHIFT_BITS;		\
        ugni_tag = ugni_tag | (tag & UGNIDEV_TAG_BITS);		\
}

/* get the tag from the bits */ 
#define UGNIDEV_GET_TAG(ugni_tag, tag)      		\
{                                              		\
	tag = (int) (ugni_tag & UGNIDEV_TAG_BITS);	\
}

/* get the context from the bits */ 
#define UGNIDEV_GET_CONTEXT(ugni_tag, context)						\
{                                                					\
	context = (int) ((ugni_tag & UGNIDEV_CONTEXT_BITS) >> UGNIDEV_TAG_SHIFT_BITS);	\
}

#endif
