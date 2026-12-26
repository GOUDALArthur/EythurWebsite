const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

export const getImageUrl = (path?: string) => {
    if (!path) return '';
    return path.startsWith('http') ? path : `${BACKEND_URL}${path}`;
};