const BACKEND_URL = import.meta.env.VITE_BACKEND_URL;

export type ImageSize = 'thumbnail' | 'medium' | 'large';

const cardImage = /^\/images\/inz-tcg\/(cards|techniques)\/(?:(thumbnail|medium|large)\/)?([^/?#]+)\.(?:jpe?g|png|webp)([?#].*)?$/i;

export const getImageUrl = (path?: string, size?: ImageSize) => {
    if (!path) return '';
    if (/^(https?:|data:|blob:)/i.test(path)) return path;

    const match = cardImage.exec(path);
    if (!match) return `${BACKEND_URL}${path}`;

    const [, category, currentSize, filename, suffix = ''] = match;
    const directory = size ?? currentSize ?? 'medium';
    return `${BACKEND_URL}/images/inz-tcg/${category}/${directory}/${filename}.webp${suffix}`;
};
