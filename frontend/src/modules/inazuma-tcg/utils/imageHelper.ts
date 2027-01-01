const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

export const getImageUrl = (path?: string) => {
    if (!path) return '';
    return /^(https?:|data:|blob:)/i.test(path) ? path : `${BACKEND_URL}${path}`;
};