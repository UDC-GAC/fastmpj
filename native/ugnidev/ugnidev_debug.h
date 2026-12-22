
#ifndef _Included_ugnidev_debug_h
#define _Included_ugnidev_debug_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stdarg.h>

//#define DEBUG

#ifdef DEBUG
#define DEBUG_TEST 1
#else
#define DEBUG_TEST 0
#endif

#define LOG(level, type, ...) \
	do { \
		if (DEBUG_TEST) { \
			if (level <= debug_level) { \
				set_msg_str(__VA_ARGS__); \
				fprintf(debug_stream, "[%s][%s:%d][R%u] %s\n", type, __FILE__, __LINE__, my_rank, msg_str); \
				fflush(debug_stream); \
			} \
		} \
	} while (0)

#define ERROR(rc, ...) \
	do { \
		set_msg_str(__VA_ARGS__); \
		fprintf(error_stream, "[ERROR][%s:%d][R%u] %s\n", __FILE__, __LINE__, my_rank, msg_str); \
		fflush(error_stream); \
		return rc; \
	} while (0)


#define LOG_WARN(...) LOG(UGNIDEV_LOG_LEVEL_WARN, "WARN", __VA_ARGS__)
#define LOG_INFO(...) LOG(UGNIDEV_LOG_LEVEL_INFO, "INFO", __VA_ARGS__)
#define LOG_DEBUG(...) LOG(UGNIDEV_LOG_LEVEL_DEBUG, "DEBUG", __VA_ARGS__)
#define LOG_TRACE(...) LOG(UGNIDEV_LOG_LEVEL_TRACE, "TRACE", __VA_ARGS__)

/* Logging levels */
typedef enum ugnidev_log_level {
	UGNIDEV_LOG_LEVEL_WARN,
	UGNIDEV_LOG_LEVEL_INFO,
	UGNIDEV_LOG_LEVEL_DEBUG,
	UGNIDEV_LOG_LEVEL_TRACE
} ugnidev_log_level_t;

#define MAX_MSG_STRING	500
va_list args;
char msg_str[MAX_MSG_STRING];

static inline void set_msg_str(char* fmt, ...)
{
    va_start(args,fmt);
    vsnprintf(msg_str, MAX_MSG_STRING, fmt, args);
    va_end(args);
}

/* Process rank */
extern uint32_t my_rank;
/* DEBUG level */
extern ugnidev_log_level_t debug_level;
/* DEBUG stream */
extern FILE *debug_stream;
/* ERROR stream */
extern FILE *error_stream;

#endif

