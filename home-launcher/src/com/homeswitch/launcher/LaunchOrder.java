package com.homeswitch.launcher;

final class LaunchOrder {
    interface Attempt { boolean open(); }

    interface Resolver {
        boolean item();
        boolean leanback();
        boolean launcher();
        boolean fallback();
        void failed(RuntimeException error);
    }

    static boolean open(final Resolver resolver) {
        return tryRoute(resolver, new Attempt() {
            @Override public boolean open() { return resolver.item(); }
        }) || tryRoute(resolver, new Attempt() {
            @Override public boolean open() { return resolver.leanback(); }
        }) || tryRoute(resolver, new Attempt() {
            @Override public boolean open() { return resolver.launcher(); }
        }) || tryRoute(resolver, new Attempt() {
            @Override public boolean open() { return resolver.fallback(); }
        });
    }

    private static boolean tryRoute(Resolver resolver, Attempt route) {
        try {
            return route.open();
        } catch (RuntimeException error) {
            resolver.failed(error);
            return false;
        }
    }
}
