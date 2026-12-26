/** @type {import('tailwindcss').Config} */
export default {
    content: [
        "./index.html",
        "./src/**/*.{vue,js,ts,jsx,tsx}",
    ],
    theme: {
        extend: {},
    },
    plugins: [],
    safelist: [
        'border-gray-400',
        'border-green-500',
        'border-blue-500',
        'border-purple-500',
        'border-yellow-400'
    ],
}