package in.truerenewables.pgcontrol.org;

/** Add-ons the owner can switch on or off. Data is kept either way. */
public enum Feature {
    FOOD(true), WISHES(true), ID_REGISTER(true), MULTI_PROPERTY(true), GST_INVOICING(false), OFFERS(false);

    public final boolean defaultEnabled;

    Feature(boolean defaultEnabled) { this.defaultEnabled = defaultEnabled; }
}
