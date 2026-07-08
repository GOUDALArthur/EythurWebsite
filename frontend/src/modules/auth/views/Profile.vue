<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useAuthStore } from '../stores/authStore';
import { supabase } from '@/lib/api/supabase';
import { apiCall } from '@/lib/api/api'
import { useRouter } from 'vue-router';
import '@/lib/styles/site-roles.css'

const authStore = useAuthStore();
const router = useRouter();

const loading = ref(true);

const profile = ref({
  id: '',
  username: '',
  email: '',
  avatar_url: '',
  role: [] as string[]
});

onMounted(async () => {
  try {
    if (!authStore.session) {
      const { data } = await supabase.auth.getSession();
      if (data.session) {
        authStore.session = data.session;
        authStore.user = data.session.user;
      } else {
        router.push('/login');
        return;
      }
    }
    await getProfileData();
  } finally {
    loading.value = false;
  }
});

const getProfileData = async () => {
  try {
    const data = await apiCall('/users/me');
    profile.value = {
      id: data.id,
      username: data.username || 'Utilisateur',
      email: data.email || '',
      avatar_url: data.avatar_url || '',
      role: data.roles || [],
    }
  } catch (error: any) {
    console.error('Erreur chargement:', error.message);
  }
};

const updateProfile = async () => {
  try {
    await apiCall('/users/me/username', {
      method: 'PUT',
      body: JSON.stringify({ username: profile.value.username })
    });
    alert("Profil mis à jour !");
  } catch (error: any) {
    alert("Erreur: " + error.message);
  }
};

const handleSignOut = async () => {
  await authStore.signOut();
};

const handleEditUsername = async () => {
  const newUsername = prompt("Entrez le nouveau nom d'utilisateur :", profile.value.username);
  if (newUsername !== null && newUsername.trim() !== "") {
    profile.value.username = newUsername.trim();
    await updateProfile();
  }
};
</script>

<template>
  <div v-if="!loading" class="container mx-auto p-4">
    <div class="username-container">
      <div class="username-wrapper">
        <h1 class="mt-1">{{ profile.username }}</h1>
        <button class="icon-button" id="edit-button" @click="handleEditUsername">
          <img src="@/lib/assets/icons/edit-icon.png" alt="Edit Icon" />
        </button>
      </div>
    </div>
    <p id="email" class="mb-4">{{ profile.email }}</p>

    <div>
      <ul class="roles-list mb-4">
        <li v-for="role in profile.role" :key="role" :class="`role-${role.toLowerCase()}`">
          {{ role }}
        </li>
      </ul>

      <button @click="handleSignOut" class="btn-outline">
        Se déconnecter
      </button>
    </div>
  </div>

</template>

<style scoped>
h1 {
  color: darkgoldenrod;
  line-height: 1.05;
}

.username-container {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  position: relative;
  width: 100%;
}

.username-wrapper {
  position: relative;
  display: inline-flex;
  align-items: center;
}

#edit-button {
  position: absolute;
  left: 100%;
  top: 70%;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  justify-content: center;
}

#edit-button img {
  width: 20px;
  height: 20px;
}

#email {
  color: darkgoldenrod;
}

/* Style spécifique pour le bouton déconnexion */
.btn-outline {
  background: transparent;
  color: #c4c3ca;
  border: 1px solid #c4c3ca;
  border-radius: 4px;
  padding: 8px 20px;
  font-size: 12px;
  text-transform: uppercase;
  cursor: pointer;
  transition: all 0.2s;
}
.btn-outline:hover {
  border-color: #ff7675;
  color: #ff7675;
}

.text-success { color: #55efc4; }
.text-danger { color: #ff7675; }
.active-text { color: goldenrod; font-weight: 700; text-transform: uppercase;}
</style>