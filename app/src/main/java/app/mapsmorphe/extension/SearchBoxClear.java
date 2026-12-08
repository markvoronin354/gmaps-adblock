package app.mapsmorphe.extension;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/**
 * The ✕ in the search box shows only on the search page, while you type, where it clears the text. Over search results
 * (and the place opened from them) the box shows the search, and the sheet under it has a ✕ of its own that closes it:
 * two ✕ that do the same, so the box's is left out there.
 * <p>
 * The search box is laid out from its view model, and whether the ✕ is left out is a binding of that layout: a lambda
 * that takes the view model and returns a Boolean. The patch hands that lambda through {@link #goneBinding}, which
 * wraps it in a proxy of the same interfaces that also leaves the ✕ out when the view model is not on the search page.
 */
@SuppressWarnings("unused")
public final class SearchBoxClear {

    private SearchBoxClear() {}

    /** Injection point: wraps the binding that tells whether the search box's ✕ is left out. */
    public static Object goneBinding(Object binding) {
        if (binding == null) return null;
        Class<?>[] interfaces = binding.getClass().getInterfaces();
        if (interfaces.length == 0) return binding;
        return Proxy.newProxyInstance(binding.getClass().getClassLoader(), interfaces, (proxy, method, args) -> {
            Object result;
            try {
                result = method.invoke(binding, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            if (Boolean.FALSE.equals(result) && args != null && args.length == 1 && args[0] != null
                    && !typing(args[0], null)) {
                return Boolean.TRUE;
            }
            return result;
        });
    }

    /**
     * The patch replaces this method: whether the search box's view model is on the search page, where you type (its
     * mode is the one the suggestions page sets). A view model of another kind keeps its ✕. The second parameter is
     * unused: it gives the patched code a register of its own.
     */
    /** Set by the module: the view model's base class and its "on the search page" getter. */
    public static volatile Class<?> base;
    public static volatile java.lang.reflect.Method searchPage;

    static boolean typing(Object model, Object unused) {
        try {
            if (base == null || searchPage == null || !base.isInstance(model)) return true;
            return (Boolean) searchPage.invoke(model);
        } catch (Throwable t) {
            return true;
        }
    }
}
