/* Qt Widgets' native QMenu and QToolTip on the SSH-forwarded XCB backend. */
#include <QApplication>
#include <QMenu>
#include <QPushButton>
#include <QWidget>
#include <cstdio>

int main(int argc, char **argv) {
    QApplication app(argc, argv);
    std::setvbuf(stdout, nullptr, _IOLBF, 0);
    std::printf("Qt %s\n", qVersion());
    app.setStyleSheet(
        "QMenu, QToolTip { background-color: #bb3388; color: white; border: 1px solid #bb3388; }"
        "QMenu::item { padding: 5px 16px; } QMenu::item:selected { background-color: #883355; }");
    QWidget main;
    main.setWindowTitle("Rootless Qt popups");
    main.resize(300, 200);
    QPushButton help("Hover here", &main);
    help.setGeometry(20, 20, 100, 34);
    help.setToolTip("Qt tooltip over SSH");
    QPushButton button("Open menu", &main);
    button.setGeometry(20, 154, 100, 34);
    QMenu menu(&main);
    auto action = menu.addAction("Activate Qt menu");
    QObject::connect(action, &QAction::triggered, [] { std::puts("menu activated"); });
    QObject::connect(&button, &QPushButton::clicked, [&] {
        menu.popup(button.mapToGlobal(QPoint(0, button.height())));
    });
    main.show();
    return app.exec();
}
