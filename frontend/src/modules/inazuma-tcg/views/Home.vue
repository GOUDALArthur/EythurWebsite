<script setup lang="ts">
import NavigationButton from "../components/NavigationButton.vue";

</script>

<template>
  <div id="top-div">
    <NavigationButton route="/inazuma/boosters" width="60vw" height="55vh">
      Ouvrir des boosters
    </NavigationButton>
    <NavigationButton route="/inazuma/collection/me" width="30vw" height="55vh">
      Mes cartes
    </NavigationButton>
  </div>
  <div id="bot-div">
    <NavigationButton route="/inazuma/teambuilder" width="92vw" height="25vh">
      Construit ton équipe
    </NavigationButton>
  </div>
</template>

<style scoped>
#top-div {
  margin: 5vh 3vw 2vw 3vw;
  display: flex;
  justify-content: center;
  gap: 2vw
}
</style>