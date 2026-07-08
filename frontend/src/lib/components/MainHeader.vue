<script setup lang="ts">
import { useAuthStore } from "@/modules/auth/stores/authStore.ts"; // Vérifiez que le chemin vers votre store est bon
import { useRouter } from "vue-router";

const authStore = useAuthStore();
const router = useRouter();

const handleLogout = async () => {
  if (confirm("Êtes-vous sûr de vraiment vraiment vous déconnecter ?")) {
    try {
      await authStore.signOut();
      await router.push("/");
    } catch (error) {
      console.error("Erreur lors de la déconnexion :", error);
      alert("Une erreur s'est produite lors de la déconnexion.");
    }
  }
}
</script>

<template>
  <header>
    <p id="header-title">Eythur</p>
    <nav>
      <router-link to="/">Accueil</router-link>
      <router-link to="/ratio">RATIØ²</router-link>
      <router-link to="/pickem">Pick'em</router-link>
      <!-- <router-link to="/pcm/results">PCM</router-link> -->
      <router-link to="/inazuma/home">Inazuma Eleven TCG</router-link>
    </nav>
    <div v-if="authStore.user" class="auth-links">
      <router-link to="/profile" v-slot="{ navigate }">
        <button class="header-button" @click="navigate">Mon profil</button>
      </router-link>
      <button class="header-button" @click="handleLogout">Déconnexion</button>
    </div>
    <div v-else class="auth-links">
      <router-link to="/login" v-slot="{ navigate }">
        <button class="header-button" @click="navigate">Connexion</button>
      </router-link>
    </div>
  </header>
</template>

<style scoped>
  header {
    width: 100%;
    display: flex;
    align-items: center;
    background-color: #151515;
    border-bottom: darkgoldenrod 3px solid;
    padding-top: 1vh;
    padding-bottom: 1.5vh;
  }

  #header-title {
    font-size: 2em;
    font-weight: bold;
    margin: auto 8vw auto 2vw;
    color: darkgoldenrod;
  }

  nav,
  .auth-links {
    display: flex;
  }

  nav {
    gap: 2vw;
  }

  nav a {
    color: darkgoldenrod;
    text-decoration: none;
    font-size: 1.5em;
  }

  nav a:hover {
    text-decoration: underline;
  }

  .auth-links {
    margin-left: auto;
    margin-right: 2vw;
    gap: 0.5vw;
  }
</style>