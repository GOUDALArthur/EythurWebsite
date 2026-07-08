import { createRouter, createWebHistory } from "vue-router";
import authRoutes from "@/modules/auth/routes.ts";
import inazumaRoutes from "@/modules/inazuma-tcg/routes.ts";
import othersRoutes from "@/modules/others/routes.ts";
import pickemRoutes from "@/modules/pickem/routes.ts";
import pcmRoutes from "@/modules/pcm/routes.ts";
import { useAuthStore } from "../modules/auth/stores/authStore.ts";
import { supabase } from "../lib/api/supabase.ts";

const routes = [
    ...authRoutes,
    ...inazumaRoutes,
    ...othersRoutes,
    ...pickemRoutes,
    ...pcmRoutes,
];

const router = createRouter({
    history : createWebHistory(),
    routes
});

router.beforeEach(async (to, from, next) => {
    const authStore = useAuthStore();

    if (!authStore.isAuthenticated) {
        await authStore.initializeAuth();
    }

    if (to.meta.requiresAuth && !authStore.isAuthenticated) {
        next({
            name: 'SiteLogin',
            query: { redirect: to.fullPath }
        });
    } else {
        next();
    }
});

export default router;