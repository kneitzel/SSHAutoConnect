/* GTK's own GTK_WINDOW_POPUP tooltips and GtkMenu on the forwarded GDK X11 backend. */
#include <gtk/gtk.h>
#include <stdio.h>

static void open_menu(GtkButton *button, GtkMenu *menu) {
    gtk_menu_popup_at_widget(menu, GTK_WIDGET(button), GDK_GRAVITY_SOUTH_WEST,
                            GDK_GRAVITY_NORTH_WEST, NULL);
}

static void activated(void) {
    puts("menu activated");
}

int main(int argc, char **argv) {
    gtk_init(&argc, &argv);
    setvbuf(stdout, NULL, _IOLBF, 0);
    printf("GTK %u.%u.%u\n", gtk_get_major_version(), gtk_get_minor_version(), gtk_get_micro_version());
    GtkCssProvider *css = gtk_css_provider_new();
    gtk_css_provider_load_from_data(css,
        "menu, tooltip.background { background-color: #bb3388; background-image: none; }"
        "menuitem label, tooltip label { color: white; }", -1, NULL);
    gtk_style_context_add_provider_for_screen(gdk_screen_get_default(), GTK_STYLE_PROVIDER(css),
                                              GTK_STYLE_PROVIDER_PRIORITY_APPLICATION);
    g_object_unref(css);

    GtkWidget *main = gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(main), "Rootless GTK popups");
    gtk_window_set_default_size(GTK_WINDOW(main), 300, 200);
    g_signal_connect(main, "destroy", G_CALLBACK(gtk_main_quit), NULL);
    GtkWidget *plane = gtk_fixed_new();
    gtk_container_add(GTK_CONTAINER(main), plane);
    GtkWidget *help = gtk_button_new_with_label("Hover here");
    gtk_widget_set_tooltip_text(help, "GTK tooltip over SSH");
    gtk_fixed_put(GTK_FIXED(plane), help, 20, 20);
    GtkWidget *button = gtk_button_new_with_label("Open menu");
    gtk_fixed_put(GTK_FIXED(plane), button, 20, 154);
    GtkWidget *menu = gtk_menu_new();
    GtkWidget *item = gtk_menu_item_new_with_label("Activate GTK menu");
    gtk_menu_shell_append(GTK_MENU_SHELL(menu), item);
    gtk_menu_attach_to_widget(GTK_MENU(menu), button, NULL);
    gtk_widget_show_all(menu);
    g_signal_connect(button, "clicked", G_CALLBACK(open_menu), menu);
    g_signal_connect(item, "activate", G_CALLBACK(activated), NULL);
    gtk_widget_show_all(main);
    gtk_main();
    return 0;
}
