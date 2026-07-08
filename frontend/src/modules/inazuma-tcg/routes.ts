import { RouterView } from "vue-router";

const routes = [
    {
        path: "/inazuma",
        component: RouterView,
        children: [
            {
                path: "home",
                name: "InazumaHome",
                component: () => import("./views/Home.vue")
            },
            {
                path: "collection",
                children: [
                    {
                        path: "me",
                        name: "InazumaMyCollection",
                        component: () => import("./views/Collection.vue")
                    },
                ],
                meta: { hideHeader: true }
            },
            {
                path: "boosters",
                name: "InazumaBoosters",
                component: () => import("./views/BoostersHome.vue"),
                meta: { hideHeader: true }
            },
            {
                path: "teambuilder",
                name: "InazumaTeamBuilder",
                component: () => import("./views/TeamBuilder.vue"),
                meta: { hideHeader: true }
            }
        ],
        meta: { requiresAuth: true }
    }
];

export default routes;