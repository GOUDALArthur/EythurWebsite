<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { renderCard, representatives } from '../utils/fusion';
import { appearances } from '../services/userCardService';
import { fetchBoosters } from '../services/boosterService';
import { getImageUrl } from '../utils/imageHelper';
import NavigationButton from "../components/NavigationButton.vue";
import "../styles/style.css"
import { loadStores } from '../utils/loadStores';
import { useAuthStore } from '@/modules/auth/stores/authStore';
import { fetchRecentUserCards } from '../services/playerCardService';
import type { RenderedCard as PlayerCard } from '../utils/fusion';
import PlayerCardBasic from '../components/PlayerCardBasic.vue';
import PlayerCardFullArt from '../components/PlayerCardFullArt.vue';
import { usePlayerStore } from '../stores/playerStore';
import { useElementStore } from '../stores/elementStore';
import { useMarketStore } from '../stores/marketStore';

const homeBoosterImages = ref<string[]>([]);
const recentCards = ref<PlayerCard[]>([]);
const isHomeContentLoaded = ref(false);
const authStore = useAuthStore();
const playerStore = usePlayerStore();
const elementStore = useElementStore();
const marketStore = useMarketStore();

const preloadImage = async (url: string) => {
  const image = new Image();
  image.src = url;
  try {
    await image.decode();
  } catch (error) {
    console.error('Impossible de charger une image de l’accueil.', url, error);
  }
};

onMounted(async () => {
  try {
    const userId = authStore.user?.id;
    const requests: Promise<unknown>[] = [loadStores().catch(error => {
      console.error('Impossible de charger les référentiels de l’accueil.', error);
    })];
    if (userId) {
      marketStore.ensureAccount(userId);
      requests.push(marketStore.loadAlerts().catch(error => {
        console.error('Impossible de charger les alertes du marché.', error);
      }));
      requests.push(Promise.all([fetchRecentUserCards(userId), appearances(userId)]).then(([cards, copies]) => {
        const best = representatives(copies);
        recentCards.value = cards.map(card => renderCard(card, best.get(card.id)));
      }).catch(error => {
        console.error("Impossible de charger les cartes du vestiaire.", error);
      }));
    }
    try {
      const boosters = await fetchBoosters();
      const images = [...new Set(boosters
        .filter(booster => booster.group.isOnHome)
        .map(booster => getImageUrl(booster.family.imageUrl))
        .filter(Boolean))];

      for (let index = images.length - 1; index > 0; index--) {
        const randomIndex = Math.floor(Math.random() * (index + 1));
        [images[index], images[randomIndex]] = [images[randomIndex], images[index]];
      }
      homeBoosterImages.value = images.slice(0, 3);
    } catch (error) {
      console.error('Impossible de charger les boosters de lâ€™accueil.', error);
    }
    await Promise.all(requests);
    const imageUrls = new Set(homeBoosterImages.value);
    recentCards.value.forEach(card => {
      if (card.imageUrl) imageUrls.add(getImageUrl(card.imageUrl));
      const player = playerStore.getPlayer(card.playerId);
      const element = player && elementStore.getElement(player.player.elementId);
      if (element?.imageUrl) imageUrls.add(getImageUrl(element.imageUrl));
    });
    await Promise.all([...imageUrls].map(preloadImage));
  } catch (error) {
    console.error("Impossible de charger les données de l’accueil.", error);
  } finally {
    isHomeContentLoaded.value = true;
  }
});
</script>

<template>
  <template v-if="isHomeContentLoaded">
  <div id="top-div">
    <NavigationButton v-if="homeBoosterImages.length" class="shop-navigation" route="/inazuma/boosters" width="60vw" height="55vh">
      <span class="shop-title text-yellow-500 font-bold uppercase tracking-wider">Boutique</span>
      <span class="shop-boosters" aria-hidden="true">
        <img v-for="(image, index) in homeBoosterImages" :key="image" :src="image" alt=""
          class="shop-booster" :style="{ '--booster-index': index }" />
      </span>
    </NavigationButton>
    <NavigationButton class="shop-navigation locker-navigation" route="/inazuma/collection/me" width="30vw" height="55vh">
      <span class="shop-title text-yellow-500 font-bold uppercase tracking-wider">Vestiaire</span>
      <span v-if="recentCards.length" class="shop-boosters locker-cards" aria-hidden="true">
        <span v-for="(card, index) in recentCards" :key="card.id" class="shop-booster locker-card"
          :style="{ '--booster-index': index }">
          <component :is="card.isFullArt ? PlayerCardFullArt : PlayerCardBasic"
            :card="card" :is-owned="true" :disable-hover="true" />
        </span>
      </span>
    </NavigationButton>
  </div>
  <div id="bot-div">
    <NavigationButton
      class="bottom-navigation market-navigation relative"
      route="/inazuma/market"
      width="20vw"
      height="25vh"
      data-testid="home-market-button"
    >
      <span class="bottom-title text-yellow-500 font-bold uppercase tracking-wider">Marché</span>
      <span
        v-if="marketStore.hasHomeDiode"
        data-testid="home-market-diode"
        role="status"
        aria-label="Alertes actives sur le marché des transferts"
        class="home-market-diode"
      />
    </NavigationButton>

    <NavigationButton class="bottom-navigation" route="/inazuma/teambuilder" width="70vw" height="25vh">
      <span class="bottom-title text-yellow-500 font-bold uppercase tracking-wider">Construit ton équipe</span>
    </NavigationButton>
  </div>
  </template>
</template>

<style scoped>
.shop-navigation {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: clamp(0.75rem, 2vw, 2rem);
  padding: clamp(1rem, 3vw, 3rem);
  overflow: hidden;
  cursor: pointer;
}

.shop-title {
  font-size: clamp(1rem, 3vw, 3.5rem);
  flex-shrink: 0;
}

.shop-boosters {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  min-width: 0;
  isolation: isolate;
}

.shop-booster {
  width: clamp(3rem, 10vw, 12rem);
  max-height: 85%;
  object-fit: contain;
  flex-shrink: 0;
  position: relative;
  z-index: calc(3 - var(--booster-index));
  opacity: calc(0.65 - var(--booster-index) * 0.2);
}

.shop-booster + .shop-booster {
  margin-left: clamp(-5.5rem, -4.5vw, -1.35rem);
}

.shop-navigation:focus-visible {
  outline: 3px solid #eab308;
  outline-offset: 4px;
}

.locker-navigation {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 0;
  isolation: isolate;
}

.locker-navigation .shop-title {
  grid-area: 1 / 1;
  justify-self: start;
  position: relative;
  z-index: 1;
  text-shadow: 0 2px 6px #000, 0 0 12px #111827;
}

.locker-cards {
  grid-area: 1 / 1;
  justify-self: end;
  height: auto;
}

.locker-card {
  display: block;
  width: clamp(3rem, 10vw, 12rem);
  pointer-events: none;
}

#top-div {
  margin: 5vh 3vw 2vw 3vw;
  display: flex;
  justify-content: center;
  gap: 2vw
}

#bot-div {
  margin: 0 3vw 3vh 3vw;
  display: flex;
  justify-content: center;
  gap: 2vw;
}

.bottom-navigation {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: clamp(0.75rem, 2vw, 2rem);
  cursor: pointer;
}

.bottom-navigation:focus-visible {
  outline: 3px solid #eab308;
  outline-offset: 4px;
}

.bottom-title {
  font-size: clamp(0.95rem, 2.2vw, 2.25rem);
}

.home-market-diode {
  position: absolute;
  top: 1.5rem;
  right: 2.75rem;
  width: 1rem;
  height: 1rem;
  border-radius: 9999px;
  background-color: #facc15;
  border: 2px solid #030712;
  box-shadow: 0 0 12px rgba(250, 204, 21, 0.9);
}

@media (max-width: 640px) {
  #bot-div {
    flex-direction: column;
    align-items: stretch;
    gap: 1rem;
    margin: 1rem 4vw 2rem 4vw;
  }

  #bot-div .bottom-navigation {
    width: 100%;
    height: auto;
    min-height: 4.75rem;
    border-radius: 2rem;
    padding: 1rem 1.5rem;
  }

  #bot-div .home-market-diode {
    top: 0.9rem;
    right: 1.25rem;
  }
}
</style>


