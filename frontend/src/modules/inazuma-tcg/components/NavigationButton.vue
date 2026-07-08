<script setup lang="ts">
import { useRouter } from "vue-router";

const props = defineProps<{
  route: string,
  width?: string,
  height?: string
}>()
const router = useRouter()

const handleClick = () => {
  router.push(props.route);
}
</script>

<template>
<button type="button" class="ie-navigation-button" @click="handleClick">
  <slot />
</button>
</template>

<style scoped>
.ie-navigation-button {
  width: v-bind('props.width || "150px"');
  height: v-bind('props.height || "150px"');
  border-radius: 100px;
  border: solid 0.25em darkgoldenrod;
  box-shadow: 10px 10px 20px black;
  background-color: #111827;
}
</style>