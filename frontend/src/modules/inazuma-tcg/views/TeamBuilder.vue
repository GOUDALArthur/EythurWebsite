<script setup lang="ts">
import BackButton from "../components/BackButton.vue";

</script>

<template>
<div class="bg-gray-900 flex-1 overflow-x-hidden">

  <BackButton :to="{ name: 'InazumaHome' }" />

  Bientôt disponible...
</div>
</template>

<style scoped>
div {
  color: darkgoldenrod;
  text-align: center;
  padding-top: 35vh;
  font-size: 4rem;
}
</style>