/* A GTK 3 window and modal transient dialog on the SSH-forwarded GDK X11 backend. */
#include <gtk/gtk.h>
#include <stdio.h>

static void response(GtkDialog *dialog, gint id, GtkEntry *entry) {
    if (id == GTK_RESPONSE_ACCEPT) printf("gtk accepted %s\n", gtk_entry_get_text(entry));
    else printf("gtk dialog closed\n");
    gtk_widget_destroy(GTK_WIDGET(dialog));
}

static gboolean closing(GtkWidget *window, GdkEvent *event, gpointer data) {
    (void) window;
    (void) event;
    (void) data;
    puts("gtk main closed");
    return FALSE;
}

int main(int argc, char **argv) {
    gtk_init(&argc, &argv);
    setvbuf(stdout, NULL, _IOLBF, 0);
    printf("GTK %u.%u.%u\n", gtk_get_major_version(), gtk_get_minor_version(), gtk_get_micro_version());
    GtkWidget *main = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(main), "Rootless GTK main");
    gtk_window_set_default_size(GTK_WINDOW(main), 360, 220);
    gtk_container_add(GTK_CONTAINER(main), gtk_label_new("GTK main window over SSH"));
    g_signal_connect(main, "delete-event", G_CALLBACK(closing), NULL);
    g_signal_connect(main, "destroy", G_CALLBACK(gtk_main_quit), NULL);
    gtk_widget_show_all(main);
    GtkWidget *dialog = gtk_dialog_new_with_buttons("Rootless GTK dialog", GTK_WINDOW(main),
            GTK_DIALOG_MODAL | GTK_DIALOG_DESTROY_WITH_PARENT,
            "_OK", GTK_RESPONSE_ACCEPT, NULL);
    gtk_window_set_default_size(GTK_WINDOW(dialog), 270, 130);
    GtkWidget *entry = gtk_entry_new();
    GtkWidget *content = gtk_dialog_get_content_area(GTK_DIALOG(dialog));
    gtk_box_pack_start(GTK_BOX(content), gtk_label_new("Type the fixture text"), FALSE, FALSE, 8);
    gtk_box_pack_start(GTK_BOX(content), entry, FALSE, FALSE, 8);
    gtk_dialog_set_default_response(GTK_DIALOG(dialog), GTK_RESPONSE_ACCEPT);
    gtk_entry_set_activates_default(GTK_ENTRY(entry), TRUE);
    g_signal_connect(dialog, "response", G_CALLBACK(response), entry);
    gtk_widget_show_all(dialog);
    gtk_widget_grab_focus(entry);
    gtk_main();
    return 0;
}
