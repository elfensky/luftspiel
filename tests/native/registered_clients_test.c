/* The list of the senders that paired with the PIN: usage registered_clients_test <file> */
#include "registered_clients.h"

#define CHECK(x) do { if (!(x)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #x); exit(1); } } while (0)

static const char *key(int i) {
    static char text[32];
    snprintf(text, sizeof(text), "key-%d=", i);
    return text;
}

/* in the order of the file, and without a change of the order in memory */
static bool has(const registered_clients_t *list, int i) {
    for (int n = 0; n < list->count; n++) if (!strcmp(list->keys[n], key(i))) return true;
    return false;
}

int main(int argc, char **argv) {
    CHECK(argc == 2);
    const char *path = argv[1];
    registered_clients_t list = { 0 }, again = { 0 };

    /* a file of an older version: 16 keys, and an empty and a double line */
    FILE *f = fopen(path, "w");
    CHECK(f);
    for (int i = 1; i <= 16; i++) fprintf(f, "%s\n", key(i));
    fprintf(f, "\n%s\r\n", key(16));
    CHECK(fclose(f) == 0);
    registered_clients_load(&list, path);
    CHECK(list.count == 16 && has(&list, 1) && has(&list, 16));

    CHECK(registered_clients_add(&list, key(17)));
    CHECK(list.count == 16 && !has(&list, 1) && has(&list, 2) && has(&list, 17));
    registered_clients_load(&again, path);
    CHECK(again.count == 16 && !has(&again, 1));
    for (int i = 2; i <= 17; i++) CHECK(has(&again, i));
    registered_clients_free(&again);
    puts("PASS the 17th sender is remembered, also after a restart; the oldest one is not");

    /* sender 2 is now the oldest, but it is in use */
    CHECK(registered_clients_use(&list, key(2)) && !registered_clients_use(&list, key(1)));
    CHECK(registered_clients_add(&list, key(2)) && list.count == 16);
    CHECK(registered_clients_add(&list, key(18)));
    registered_clients_load(&again, path);
    CHECK(has(&again, 2) && !has(&again, 3) && has(&again, 18) && again.count == 16);
    registered_clients_free(&again);
    puts("PASS a sender in use stays, and a known sender takes no second place");

    /* no place to write: valid until the receiver stops, and the old file stays */
    free(list.path);
    list.path = strdup("/no-such-folder/clients");
    CHECK(!registered_clients_add(&list, key(19)) && has(&list, 19));
    registered_clients_load(&again, path);
    CHECK(again.count == 16 && has(&again, 2) && !has(&again, 19));
    registered_clients_free(&again);
    registered_clients_free(&list);
    registered_clients_load(&list, NULL);
    CHECK(registered_clients_add(&list, key(1)) && list.count == 1);
    registered_clients_free(&list);
    puts("PASS without a file the list is in memory");
    return 0;
}
