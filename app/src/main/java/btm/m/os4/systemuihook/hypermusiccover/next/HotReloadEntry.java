// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.os4.systemuihook.hypermusiccover.next;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Public facade over the package-private hot-reload machinery in this package, so the
 * module entry that registered the music-cover hooks (HyperSystemUiModule, a different
 * package) can feed and drive it. Adds no behaviour of its own: every method delegates
 * to the existing implementation.
 */
public final class HotReloadEntry {

    private HotReloadEntry() {
    }

    /** Feeds the machinery's process tracking; call first in the entry's onPackageLoaded. */
    public static void onPackageLoaded(String pkg, ClassLoader cl) {
        HotReload.onPackageLoaded(pkg, cl);
    }

    /** Whether this process is on the machinery's supported list. */
    public static boolean isSupportedProcess(String processName) {
        return processName != null && HotReloadPolicy.SUPPORTED.contains(processName);
    }

    /**
     * The retirement half. Owns the saved instance state when it returns true: the state
     * is the machinery's own encoding, recognised again by {@link #isMusicCoverState}.
     */
    public static boolean retire(XposedModuleInterface.HotReloadingParam param) {
        return HotReload.retire(param);
    }

    /** The adoption half; attaches the new generation's module instance first. */
    public static void adopt(XposedInterface api,
                             XposedModuleInterface.HotReloadedParam param) {
        Xp.attach(api);
        HotReload.adopt(param);
    }

    /** Whether a saved instance state belongs to the music-cover machinery. */
    public static boolean isMusicCoverState(Object saved) {
        try {
            return HotReloadState.decode(saved) != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
