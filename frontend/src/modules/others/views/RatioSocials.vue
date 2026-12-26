<script setup lang="ts">
import {onMounted, ref} from 'vue';
import {apiCall} from "@/lib/api/api";

const loading = ref(true);
const discordInviteCode = 'JKK2t5F8Cm';
const serverIcon = ref('');
const targetAvatars = [
  "668873820043477002",
  '386256159725846529',
  '524926551431708674',
  "339773674972381184",
  '366142323966476290',
  "502139564475940865",
  '339693836169248769',
  "440082382536572941",
  "429307989011202048"
]
const avatars = ref<any[]>([]);

const fetchAvatars = async () => {
  const promises = targetAvatars.map(id => apiCall(`/discord/user/${id}`));
  avatars.value = await Promise.all(promises);
};

onMounted(async () => {
  try {
    const response = await fetch(`https://discord.com/api/v9/invites/${discordInviteCode}`);
    const data = await response.json();

    if (data.guild && data.guild.icon) {
      serverIcon.value = `https://cdn.discordapp.com/icons/${data.guild.id}/${data.guild.icon}.png`;
    }
  } catch (error) {
    console.error("Impossible de charger l'icône Discord", error);
  }
  try {
    await fetchAvatars();
  } catch (error) {
    console.error("Erreur lors de la récupération des avatars", error);
  } finally {
    loading.value = false;
  }
});
</script>

<template>
<div v-if="!loading">
  <div id="discord-container">
    <div class="side-panel">
      <img v-if="serverIcon" :src="serverIcon" alt="pp du serveur" id="discord-pp" />
    </div>
    <div id="discord-invitation-container">
      <div class="curved-arrow" id="left-arrow"></div>
      <div>
        <h1>Rejoins le serveur !</h1>
        <a :href="`https://discord.gg/${discordInviteCode}`" target="_blank" rel="noopener noreferrer">
          <img src="@/lib/assets/img/discord.png" alt="Rejoins le Discord" id="discord-link" />
        </a>
      </div>
      <div class="curved-arrow" id="right-arrow"></div>
    </div>
    <div class="side-panel avatars-list">
      <div v-for="member in avatars" :key="member.id">
        <img :src="member.avatar_url" :alt="`Avatar de ${member.username}`" width="65" height="65" />
      </div>
    </div>
  </div>

  <!--  <div id="others-container">
    <p>Plus de RATIØ² :</p>
    <ul>
      <li>
        <div class="youtube-container">
          <a href="https://www.youtube.com/@ratio2" target="_blank" rel="noopener noreferrer">
            <img src="@/lib/assets/img/youtube.png" alt="YouTube Logo" width="50" height="50" />
            <span>Chaîne YouTube</span>
          </a>
        </div>
      </li>
    </ul>
  </div> -->
</div>
</template>

<style scoped>
h1 {
  color: darkgoldenrod;
  font-size: 7em;
  margin-top: 2vh;
  animation: pulse 2s infinite ease-in-out alternate;
}

@keyframes pulse {
  from {
    transform: scale(1);
  }
  to {
    transform: scale(1.1);
  }
}

#discord-container {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  width: 100%
}

#discord-invitation-container {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 1vw;
  margin-left: 1vw;
}

#discord-link {
  width: 35vw;
  margin-top: 1.5vh;
  background-color: #202020;
  padding-left: 1vw;
  padding-right: 1vw;
  border-radius: 60px;
}

.curved-arrow {
  height: 28vh;
  aspect-ratio: 304 / 512;

  -webkit-mask-image: url('@/lib/assets/img/curved-arrow.png');
  mask-image: url('@/lib/assets/img/curved-arrow.png');

  -webkit-mask-size: contain;
  mask-size: contain;
  -webkit-mask-repeat: no-repeat;
  mask-repeat: no-repeat;
  -webkit-mask-position: center;
  mask-position: center;
  background-color: darkgoldenrod;
}

#left-arrow {
  animation: point-inward-left-arrow 2s infinite ease-in-out alternate;
  transform-origin: bottom left;
}

@keyframes point-inward-left-arrow {
  from {
    transform: translateY(-90%) translateX(140%) scaleY(-1) scaleX(-1) rotate(-15deg);
  }
  to {
    transform: translateY(-90%) translateX(115%) scaleY(-1) scaleX(-1) rotate(5deg);
  }
}

#right-arrow {
  animation: point-inward-right-arrow 2s infinite ease-in-out alternate;
  transform-origin: bottom left;
}

@keyframes point-inward-right-arrow {
  from {
    transform: translateY(-90%) translateX(0%) scaleY(-1) rotate(0deg);
  }
  to {
    transform: translateY(-90%) translateX(-25%) scaleY(-1) rotate(-20deg);
  }
}

#discord-pp {
  width: 150px;
  height: 150px;
  border-radius: 25%;
  transform: rotate(-25deg);
}

.side-panel {
  display: flex;
  justify-content: center;
  align-items: center;
}

.avatars-list {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding: 0 20px;
  justify-content: center;
}

.avatars-list img {
  border-radius: 50%;
  box-shadow: 0 4px 6px rgba(0,0,0,0.3);
}
</style>