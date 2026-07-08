const routes = [
    {
        path: "/login",
        name: "SiteLogin",
        component: () => import("./views/Login.vue"),
    },
    {
        path: "/profile",
        name: "SiteProfile",
        component: () => import("./views/Profile.vue"),
    }
];

export default routes;