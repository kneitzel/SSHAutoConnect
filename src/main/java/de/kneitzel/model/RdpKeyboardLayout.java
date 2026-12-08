package de.kneitzel.model;

import de.neitzel.rdp.RdpOptions;

import java.util.Locale;

/** The Windows keyboard layout expected by a saved RDP endpoint. */
public enum RdpKeyboardLayout {
    /** Uses the existing application-language suggestion. */
    LEGACY,
    /** Targets a German Windows keyboard layout. */
    GERMAN,
    /** Targets a US Windows keyboard layout. */
    US;

    /**
     * Resolves the endpoint setting to a concrete Windows layout for one session.
     *
     * @param applicationLocale locale used for the previous behavior
     * @return Windows layout advertised to the server
     */
    public RdpOptions.Layout resolve(Locale applicationLocale) {
        return effective(applicationLocale) == GERMAN ? RdpOptions.Layout.GERMAN : RdpOptions.Layout.US;
    }

    /**
     * Selects the concrete layout displayed in a newly opened Windows tab.
     *
     * @param applicationLocale locale used for the previous behavior
     * @return the effective German or US selection
     */
    public RdpKeyboardLayout effective(Locale applicationLocale) {
        if (this != LEGACY) return this;
        return Locale.GERMAN.getLanguage().equals(applicationLocale.getLanguage()) ? GERMAN : US;
    }

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return switch (this) {
            case LEGACY -> "Previous behavior";
            case GERMAN -> "Deutsch (Windows)";
            case US -> "US (Windows)";
        };
    }
}
