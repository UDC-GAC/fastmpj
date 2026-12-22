
#include "ugnidev_ptr_array.h"


ugnidev_error_t ptr_array_create(ugnidev_ptr_array_t *array, uint32_t initial_size, uint32_t max_size, uint32_t block_size)
{
	size_t num_bytes;

	/* Error check */
	if(array == NULL || initial_size == 0 || initial_size > max_size || max_size < block_size)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	array->max_size = max_size;
	array->block_size = block_size;
	array->size = (initial_size > 0 ? initial_size : block_size);
	array->number_free = array->size;
	num_bytes = array->size * sizeof(void*);

	/* Allocate and set the array to NULL */   
	array->addr = (void **)calloc(num_bytes, 1);
	if (array->addr == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "calloc returned error %d: %s", errno, strerror(errno));

	LOG_INFO("Array has been created with %u elements (max_size %u, block_size %u)", array->size, array->max_size, array->block_size);

	return UGNIDEV_OK;
}

static bool ptr_array_grow(ugnidev_ptr_array_t *array)
{
	uint32_t i, new_size;
	void *p = NULL;

	new_size = array->size + array->block_size;

	if(new_size > array->max_size)
		return false;

	p = (void **)realloc(array->addr, new_size*sizeof(void *));
	if (p == NULL)
		return false;

	array->number_free = array->block_size;
	array->addr = (void**)p;

	for (i = array->size; i < new_size; i++)
		array->addr[i] = NULL;

	LOG_WARN("Array has been expanded with new %u elements", array->block_size);

	array->size = new_size;

	return true;
}

ugnidev_error_t ptr_array_add_item(ugnidev_ptr_array_t *array, void *ptr, uint32_t *index)
{
	uint32_t i;

	if(ptr == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if (array->number_free == 0)
	{
		/* need to grow array */
		if (ptr_array_grow(array) == false)
			ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "Array can not be expanded");
	}

	/*
	 * add pointer to array and return the index
	 */
	*index = array->lowest_free;
	array->addr[*index] = ptr;
	array->number_free--;

	/* Update lowest_free */
	if (array->number_free > 0)
	{
		for (i = array->lowest_free + 1; i<array->size; i++)
		{
			if (array->addr[i] == NULL)
			{
				array->lowest_free = i;
				return UGNIDEV_OK;
			}
		}
	}

	array->lowest_free = array->size;

	return UGNIDEV_OK;
}

ugnidev_error_t ptr_array_free_item(ugnidev_ptr_array_t *array, uint32_t index)
{
	if(array->size <= index)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if (index < array->lowest_free)
		array->lowest_free = index;
 
	if(array->addr[index] != NULL)
	{
		array->number_free++;
		array->addr[index] = NULL;
	}

	return UGNIDEV_OK;
}

void* ptr_array_get_item(ugnidev_ptr_array_t *array, uint32_t index)
{
	if(array->size <= index) return NULL;

	return array->addr[index];
}

void* ptr_array_get_and_free_item(ugnidev_ptr_array_t *array, uint32_t index)
{
	if(array->size <= index) return NULL;

	void *p = array->addr[index];

	ptr_array_free_item(array, index);

	return p;
}

ugnidev_error_t ptr_array_set_item(ugnidev_ptr_array_t *array, uint32_t index, void *ptr)
{
	uint32_t i;

	if(ptr == NULL || array->size <= index)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	array->addr[index] = ptr;
	array->number_free--;

	/* Reset lowest_free if required */
	if (index == array->lowest_free)
	{
		array->lowest_free = array->size;

		for (i=index; i<array->size; i++)
		{
			if (array->addr[i] == NULL)
			{
				array->lowest_free = i;
				break;
			}                    
		}
	}

	return UGNIDEV_OK;
}

uint32_t ptr_array_get_size(ugnidev_ptr_array_t *array)
{
	return array->size;
}

void prt_array_destroy(ugnidev_ptr_array_t *array)
{
	if(array == NULL) return;

	/* free array */
	if(array->addr != NULL)
	{
        	free(array->addr);
		array->addr = NULL;
	}

	LOG_INFO("Array with %u elements has been destroyed (number_free %u)", array->size, array->number_free);
 
	array->lowest_free = 0;
	array->number_free = 0;
	array->size = 0;
	array->max_size = 0;
	array->block_size = 0;
}

