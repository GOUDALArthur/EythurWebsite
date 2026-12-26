const routes = [
    {
        path: "/inazuma",
        component: () => import("./views/InazumaLayout.vue"),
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
                        path: "fusion",
                        name: "InazumaFusion",
                        component: () => import("./views/Fusion.vue")
                    },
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
                path: "teambuilder/:id",
                name: "InazumaLineupEditor",
                component: () => import("./views/LineupEditor.vue"),
                meta: { hideHeader: true }
            },
            {
                path: "teambuilder",
                name: "InazumaTeamBuilder",
                component: () => import("./views/TeamBuilder.vue"),
                meta: { hideHeader: true }
            },
            {
                path: "market",
                name: "InazumaMarket",
                component: () => import("./views/Market.vue"),
                meta: { hideHeader: true }
            }
        ],
        meta: { requiresAuth: true }
    }
];

export default routes;
