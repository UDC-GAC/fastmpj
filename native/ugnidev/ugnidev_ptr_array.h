
#ifndef _Included_ugnidev_ptr_array_h
#define _Included_ugnidev_ptr_array_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>
#include "ugnidev_priv.h"
#include "ugnidev_debug.h"


typedef struct ugnidev_ptr_array
{
	uint32_t 	size;		/* Size of the array (i.e., number of elements in addr) */
	uint32_t	max_size;	/* Maximum size of the array */
	uint32_t	block_size;	/* Block size for each allocation */
	uint32_t	number_free;	/* Number of free elements in the array */
	uint32_t	lowest_free;	/* Index of lowest free element */
	void		**addr;		/* Pointer to array of pointers */
} ugnidev_ptr_array_t;


ugnidev_error_t ptr_array_create(ugnidev_ptr_array_t *array, uint32_t initial_size, uint32_t max_size, uint32_t block_size);
uint32_t ptr_array_get_size(ugnidev_ptr_array_t *array);
ugnidev_error_t ptr_array_add_item(ugnidev_ptr_array_t *array, void *ptr, uint32_t *index);
ugnidev_error_t ptr_array_free_item(ugnidev_ptr_array_t *array, uint32_t index);
void* ptr_array_get_item(ugnidev_ptr_array_t *array, uint32_t index);
ugnidev_error_t ptr_array_set_item(ugnidev_ptr_array_t *array, uint32_t index, void *ptr);
void* ptr_array_get_and_free_item(ugnidev_ptr_array_t *array, uint32_t index);
void prt_array_destroy(ugnidev_ptr_array_t *array);

#endif

