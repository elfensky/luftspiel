/*
 * The keys of the senders that paired with the PIN, one per line in a file, so that they stay
 * paired after a restart. The list is full at 16: a new sender then replaces the one that
 * was not used for the longest time.
 */

#ifndef REGISTERED_CLIENTS_H
#define REGISTERED_CLIENTS_H

#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define REGISTERED_CLIENTS_MAX 16

typedef struct {
    char *keys[REGISTERED_CLIENTS_MAX];     /* the last one is the newest */
    int count;
    char *path;                             /* NULL: only in memory */
} registered_clients_t;

/* true if the key is in the list; it is then the newest. The file gets this order with the next new key. */
static inline bool registered_clients_use(registered_clients_t *list, const char *key) {
    for (int i = 0; i < list->count; i++) {
        if (strcmp(list->keys[i], key) == 0) {
            char *found = list->keys[i];
            memmove(&list->keys[i], &list->keys[i + 1], (size_t)(list->count - 1 - i) * sizeof(char *));
            list->keys[list->count - 1] = found;
            return true;
        }
    }
    return false;
}

static inline void registered_clients_put(registered_clients_t *list, const char *key) {
    if (!key[0] || registered_clients_use(list, key)) return;
    char *copy = strdup(key);
    if (!copy) return;
    if (list->count == REGISTERED_CLIENTS_MAX) {
        free(list->keys[0]);
        list->count--;
        memmove(&list->keys[0], &list->keys[1], (size_t)list->count * sizeof(char *));
    }
    list->keys[list->count++] = copy;
}

/* writes a new file and then renames it: a loss of power does not lose the old list */
static inline bool registered_clients_save(const registered_clients_t *list) {
    if (!list->path) return true;
    char temp[1024];
    if (snprintf(temp, sizeof(temp), "%s.tmp", list->path) >= (int)sizeof(temp)) return false;
    FILE *f = fopen(temp, "w");
    if (!f) return false;
    bool saved = true;
    for (int i = 0; i < list->count; i++) {
        if (fprintf(f, "%s\n", list->keys[i]) < 0) saved = false;
    }
    if (fflush(f) != 0 || fsync(fileno(f)) != 0) saved = false;
    if (fclose(f) != 0) saved = false;
    if (saved && rename(temp, list->path) == 0) return true;
    remove(temp);
    return false;
}

/* false if the new key is not in the file; it is then valid until the receiver stops */
static inline bool registered_clients_add(registered_clients_t *list, const char *key) {
    if (registered_clients_use(list, key)) return true;
    registered_clients_put(list, key);
    return registered_clients_save(list);
}

static inline void registered_clients_load(registered_clients_t *list, const char *path) {
    free(list->path);
    list->path = path ? strdup(path) : NULL;
    FILE *f = path ? fopen(path, "r") : NULL;
    if (!f) return;
    char line[1024];
    while (fgets(line, sizeof(line), f)) {
        line[strcspn(line, "\r\n")] = '\0';
        registered_clients_put(list, line);
    }
    fclose(f);
}

static inline void registered_clients_free(registered_clients_t *list) {
    for (int i = 0; i < list->count; i++) free(list->keys[i]);
    free(list->path);
    memset(list, 0, sizeof(*list));
}

#endif
