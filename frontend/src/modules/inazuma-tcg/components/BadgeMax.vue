<script setup lang="ts">
</script>

<template>
  <div class="max-badge">
    <svg viewBox="0 0 100 100" class="badge-bg" xmlns="http://www.w3.org/2000/svg">
      <polygon
          points="50.0,4.0 56.1,11.5 64.2,6.3 67.7,15.3 77.0,12.8 77.6,22.4 87.2,23.0 84.7,32.3 93.7,35.8 88.5,43.9 96.0,50.0 88.5,56.1 93.7,64.2 84.7,67.7 87.2,77.0 77.6,77.6 77.0,87.2 67.7,84.7 64.2,93.7 56.1,88.5 50.0,96.0 43.9,88.5 35.8,93.7 32.3,84.7 23.0,87.2 22.4,77.6 12.8,77.0 15.3,67.7 6.3,64.2 11.5,56.1 4.0,50.0 11.5,43.9 6.3,35.8 15.3,32.3 12.8,23.0 22.4,22.4 23.0,12.8 32.3,15.3 35.8,6.3 43.9,11.5"
      />
    </svg>

    <span class="text">MAX</span>
  </div>
</template>

<style scoped>
.max-badge {
  /* Positionnement pour superposer le texte et le SVG */
  position: relative;
  display: inline-flex;
  justify-content: center;
  align-items: center;

  width: 100px;
  height: 100px;

  user-select: none;
}

.badge-bg {
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;

  filter: drop-shadow(0 4px 4px rgba(0, 0, 0, 0.3));
}

.badge-bg polygon {
  fill: #ac0909;
  stroke: goldenrod;
  stroke-width: 3;
  stroke-linejoin: miter;
}

.text {
  position: relative;
  z-index: 1;
  color: goldenrod;
  font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
  font-weight: 900;
  font-size: 22px;
  letter-spacing: 1px;
}
</style>