
#include "ugnidev_list.h"


ugnidev_free_list_t free_item_list;


static inline bool empty_free_list(ugnidev_free_list_t *list)
{
	bool result = (list->first == NULL)? true : false;
	return result;
}

static inline ugnidev_error_t insert_new_item(ugnidev_free_list_t *list)
{
        ugnidev_list_item_t *new = NULL;

	new = (ugnidev_list_item_t*)malloc(sizeof(ugnidev_list_item_t));

        if(new == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	new->item = NULL;
        new->next = NULL;

        if(empty_free_list(list))
                list->first = new;
        else
                list->last->next = new;

        list->last = new;
	list->size++;

        return UGNIDEV_OK;
}

static inline ugnidev_error_t create_free_list(ugnidev_free_list_t *list)
{
	ugnidev_error_t rc;
	int i;

	list->first = NULL;
	list->last = NULL;
	list->size = 0;

	for (i=0;i<UGNIDEV_FREE_LIST_ITEM_SIZE;i++)
	{
		rc = insert_new_item(list);
		if(rc != UGNIDEV_OK)
			return rc;
	}

	if(list->size != UGNIDEV_FREE_LIST_ITEM_SIZE)
		ERROR(UGNIDEV_ERR_INTERNAL, "Incorrect list size (list->size %u, size %u)", list->size, UGNIDEV_FREE_LIST_ITEM_SIZE);

	LOG_INFO("Free item list has been created with %u entries (entry size is %u)", list->size, sizeof(ugnidev_list_item_t));

	return UGNIDEV_OK;
}

static inline void destroy_free_list(ugnidev_free_list_t *list)
{
	ugnidev_list_item_t *current;
	int count = 0;

        if(empty_free_list(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;
                free(current);
		list->size--;
		count++;
                current = list->first;
        }

	LOG_INFO("Free item list has been destroyed (%u entries have been freed)", count);

	list->first = NULL;
        list->last  = NULL;
	list->size  = 0;
}

static inline ugnidev_list_item_t* get_free_item(ugnidev_free_list_t *list)
{
	ugnidev_error_t rc;
	ugnidev_list_item_t *item = NULL;

	if(empty_free_list(list))
        {
		rc = insert_new_item(list);
		if(rc != UGNIDEV_OK)
			return NULL;

		LOG_WARN("Free item list was empty. New item has been added");
	}

	item = list->first;
	list->first = list->first->next;

	if (item->next == NULL)
		list->last = NULL;

	list->size--;

	LOG_TRACE("Got item 0x%x",item);

	return item;
}

static inline void put_free_item(ugnidev_free_list_t *list, ugnidev_list_item_t *item)
{
	item->item = NULL;
	item->next = NULL;

	if(empty_free_list(list))
		list->first = item;
	else
		list->last->next = item;

	list->last = item;
	list->size++;

	LOG_TRACE("Put item 0x%x",item);
}

ugnidev_error_t create_list(ugnidev_list_t *list)
{
	ugnidev_error_t rc;

	list->first = NULL;
	list->last = NULL;
	list->size = 0;

	if(empty_free_list(&free_item_list))
	{
		rc = create_free_list(&free_item_list);
		if(rc != UGNIDEV_OK)
			return rc;
	}

	return UGNIDEV_OK;
}

uint32_t get_list_size(ugnidev_list_t *list)
{
	return list->size;
}

bool empty_list(ugnidev_list_t *list)
{
	bool result = (list->first == NULL)? true : false;
	return result;
}

ugnidev_error_t prepend_item(ugnidev_list_t *list, void *item)
{
	ugnidev_list_item_t *new = NULL;

	if((new = get_free_item(&free_item_list)) == NULL)
		return UGNIDEV_ERR_OUT_OF_MEMORY;

	new->item = item;
	new->next = list->first;

	if(empty_list(list))
		list->last = new;

	list->first = new;
	list->size++;

	LOG_TRACE("Prepend new item: 0x%x->0x%x",new, new->item);

	return UGNIDEV_OK;
}

ugnidev_error_t append_item(ugnidev_list_t *list, void *item)
{
	ugnidev_list_item_t *new = NULL;

	if((new = get_free_item(&free_item_list)) == NULL)
		return UGNIDEV_ERR_OUT_OF_MEMORY;

	new->item = item;
	new->next = NULL;

	if(empty_list(list))
		list->first = new;
	else
		list->last->next = new;

	list->last = new;
	list->size++;

	LOG_TRACE("Append new item: 0x%x->0x%x",new, new->item);

	return UGNIDEV_OK;
}

ugnidev_error_t remove_item(ugnidev_list_t *list, void *item)
{
	ugnidev_list_item_t *current, *previous;

	if(empty_list(list))
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "List is empty");

	current = list->first;
	previous = NULL;

	while(current != NULL)
	{
		if(current->item == item)
		{
			if(current == list->first)
				list->first = current->next;
			if(current == list->last)
				list->last = previous;
			if(previous != NULL)
				previous->next = current->next;

			list->size--;

			put_free_item(&free_item_list, current);

			LOG_TRACE("Removed item: 0x%x->0x%x",current, item);

			return UGNIDEV_OK;
		}
		previous = current;
		current = current->next;
	}

	ERROR(UGNIDEV_ERR_NOT_FOUND, "Item 0x%x not found",item);
}

void destroy_list(ugnidev_list_t *list)
{
	ugnidev_list_item_t *current;
	int count = 0;

	destroy_free_list(&free_item_list);

        if(empty_list(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;
                free(current);
		list->size--;
		count++;
                current = list->first;
        }

	LOG_INFO("List with %u elements has been destroyed", count);

	list->first = NULL;
        list->last  = NULL;
	list->size  = 0;
}

