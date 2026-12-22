
#ifndef _Included_ugnidev_list_h
#define _Included_ugnidev_list_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include "ugnidev_priv.h"
#include "ugnidev_debug.h"


/* Number of pre-allocated items in the free list */
#define UGNIDEV_FREE_LIST_ITEM_SIZE	1024

typedef struct ugnidev_list_item {
	void				*item;	/* Pointer to this item */
	struct ugnidev_list_item	*next;	/* Pointer to the next item in the list */
} ugnidev_list_item_t;

typedef struct ugnidev_list {
	ugnidev_list_item_t	*first;
	ugnidev_list_item_t	*last;
	uint32_t 		size;	/* Size of the list (i.e., number of elements) */
} ugnidev_list_t;

typedef struct ugnidev_free_list {
	ugnidev_list_item_t	*first;
	ugnidev_list_item_t	*last;
	uint32_t 		size;	/* Size of the list (i.e., number of elements) */
} ugnidev_free_list_t;


ugnidev_error_t create_list(ugnidev_list_t *list);
bool empty_list(ugnidev_list_t *list);
uint32_t get_list_size(ugnidev_list_t *list);
ugnidev_error_t prepend_item(ugnidev_list_t *list, void *item);
ugnidev_error_t append_item(ugnidev_list_t *list, void *item);
ugnidev_error_t remove_item(ugnidev_list_t *list, void *item);
void destroy_list(ugnidev_list_t *list);


#endif

