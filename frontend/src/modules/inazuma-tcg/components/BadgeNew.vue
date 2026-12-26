<script setup lang="ts">
</script>

<template>
  <div class="new-badge">
    <span>NEW</span>
  </div>
</template>

<style scoped>
.new-badge {
  display: inline-flex;
  justify-content: center;
  align-items: center;

  width: 80px;
  height: 40px;

  border-radius: 6px;

  background-color: #ac0909;
  border: 3px solid goldenrod;

  /* Typographie */
  color: goldenrod;
  font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif;
  font-weight: 900;
  font-size: 18px;
  letter-spacing: 1px;

  user-select: none;
  box-shadow: 0 4px 6px rgba(0, 0, 0, 0.3);
  box-sizing: border-box;
}
</style>