<script setup lang="ts">
  import { ref, reactive } from 'vue';
  import { useRouter, useRoute } from 'vue-router';
  import { useAuthStore } from '../stores/authStore.ts';

  const isSignUp = ref(false);

  const router = useRouter();
  const route = useRoute();
  const authStore = useAuthStore();

  const form = reactive({
    nickname: '',
    email: '',
    password: ''
  });

  const errors = reactive({
    nickname: '',
    email: '',
    password: ''
  });

  const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

  const validate = (type: 'login' | 'signup') => {
    // Reset errors
    errors.email = '';
    errors.password = '';
    errors.nickname = '';
    let isValid = true;

    if (type === 'login') {
      if (!form.nickname) {
        errors.nickname = "Email ou pseudo requis.";
        isValid = false;
      }
      if (!form.password) {
        errors.password = "Mot de passe requis.";
        isValid = false;
      }
    }

    if (type === 'signup') {
      if (!form.email || !emailRegex.test(form.email)) {
        errors.email = "Email valide requis.";
        isValid = false;
      }
      if (!form.nickname || form.nickname.length < 2) {
        errors.nickname = "Pseudo de 2 caractères min.";
        isValid = false;
      }
      if (!form.password || form.password.length < 6) {
        errors.password = "6 caractères min.";
        isValid = false;
      }
    }

    return isValid;
  };

  const handleLogin = async () => {
    if (validate('login')) {
      try {
        await authStore.signIn(form.nickname, form.password);

        await new Promise(resolve => setTimeout(resolve, 500));

        const redirectPath = (route.query.redirect as string) || '/profile';
        router.push(redirectPath);
      } catch (error: any) {
        console.error(error);
        errors.password = "Identifiants incorrects";
      }
    }
  };

  const handleRegister = async () => {
    if (validate('signup')) {
      try {
        await authStore.signUp(form.email, form.password, form.nickname);
        alert("Compte créé ! Vérifiez vos emails.");
      } catch (error: any) {
        console.error(error);
        if (error.message.includes('unique')) {
          errors.nickname = "Ce pseudo est déjà pris.";
        } else {
          errors.email = "Erreur lors de l'inscription.";
        }
      }
    }
  };
</script>

<template>
  <div class="section">
    <div class="container">
      <div class="row justify-content-center">
        <div class="col-12 text-center align-self-center py-5">
          <div class="section pb-5 pt-5 pt-sm-2 text-center">
            <h6 class="mb-0 pb-3">
              <span :class="{ 'active-text': !isSignUp }">Connexion</span>
              <span :class="{ 'active-text': isSignUp }">Inscription</span>
            </h6>
            <input class="checkbox" type="checkbox" id="reg-log" name="reg-log" v-model="isSignUp"/>
            <label for="reg-log"></label>
            <div class="card-3d-wrap mx-auto">
              <div class="card-3d-wrapper">
                <div class="card-front">
                  <div class="center-wrap">
                    <div class="section text-center">
                      <h4 class="mb-4 pb-3">Connexion</h4>
                      <form @submit.prevent="handleLogin" novalidate>
                        <div class="form-group">
                          <input
                              type="text"
                              v-model="form.nickname"
                              class="form-style"
                              :class="{ 'input-error': errors.nickname }"
                              placeholder="Nom d'utilisateur"
                              autocomplete="username"
                          >
                          <i class="input-icon uil uil-user"></i>
                          <span v-if="errors.nickname" class="error-msg">{{ errors.nickname }}</span>
                        </div>
                        <div class="form-group mt-2">
                          <input
                            type="password"
                            v-model="form.password"
                            class="form-style"
                            :class="{ 'input-error': errors.password }"
                            placeholder="Mot de passe"
                            autocomplete="current-password"
                          >
                          <i class="input-icon uil uil-lock-alt"></i>
                          <span v-if="errors.password" class="error-msg">{{ errors.password }}</span>
                        </div>
                        <button type="submit" class="btn mt-4">Se connecter</button>
                        <p class="mb-0 mt-4 text-center"><a href="#0" class="link">Mot de passe oublié ?</a></p>
                      </form>
                    </div>
                  </div>
                </div>

                <div class="card-back">
                  <div class="center-wrap">
                    <div class="section text-center">
                      <h4 class="mb-4 pb-3">Créer un compte</h4>
                      <form @submit.prevent="handleRegister" novalidate>
                        <div class="form-group">
                          <input
                            type="text"
                            v-model="form.nickname"
                            class="form-style"
                            :class="{ 'input-error': errors.nickname }"
                            placeholder="Nom d'utilisateur"
                            autocomplete="name"
                          >
                          <i class="input-icon uil uil-user"></i>
                          <span v-if="errors.nickname" class="error-msg">{{ errors.nickname }}</span>
                        </div>
                        <div class="form-group mt-2">
                          <input
                            type="email"
                            v-model="form.email"
                            class="form-style"
                            :class="{ 'input-error': errors.email }"
                            placeholder="Email"
                            autocomplete="email"
                          >
                          <i class="input-icon uil uil-at"></i>
                          <span v-if="errors.email" class="error-msg">{{ errors.email }}</span>
                        </div>
                        <div class="form-group mt-2">
                          <input
                            type="password"
                            v-model="form.password"
                            class="form-style"
                            :class="{ 'input-error': errors.password }"
                            placeholder="Mot de passe"
                            autocomplete="new-password"
                          >
                          <i class="input-icon uil uil-lock-alt"></i>
                          <span v-if="errors.password" class="error-msg">{{ errors.password }}</span>
                        </div>
                        <button type="submit" class="btn mt-4">S'inscrire</button>
                      </form>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
  @import url('https://fonts.googleapis.com/css?family=Poppins:400,500,600,700,800,900');
  @import url('https://unicons.iconscout.com/release/v2.1.9/css/unicons.css');

  body {
    font-family: 'Poppins', sans-serif;
    font-weight: 300;
    font-size: 15px;
    line-height: 1.7;
    color: #c4c3ca;
    background-color: #1f2029;
    overflow-x: hidden;
  }

  a {
    cursor: pointer;
    transition: all 200ms linear;
  }
  a:hover {
    text-decoration: none;
  }
  .link {
    color: #c4c3ca;
  }
  .link:hover {
    color: goldenrod;
  }
  p {
    font-weight: 500;
    font-size: 14px;
    line-height: 1.7;
  }
  h4 {
    font-weight: 600;
  }
  h6 span {
    padding: 0 20px;
    text-transform: uppercase;
    font-weight: 700;
    opacity: 0.5;
    transition: opacity 0.3s;
  }

  .active-text {
    opacity: 1 !important;
    color: goldenrod;
  }

  .section {
    position: relative;
    width: 100%;
    display: block;
  }
  [type="checkbox"]:checked,
  [type="checkbox"]:not(:checked) {
    position: absolute;
    left: -9999px;
  }
  .checkbox:checked + label,
  .checkbox:not(:checked) + label {
    position: relative;
    display: block;
    text-align: center;
    width: 60px;
    height: 16px;
    border-radius: 8px;
    padding: 0;
    margin: 10px auto;
    cursor: pointer;
    background-color: goldenrod;
  }
  .checkbox:checked + label:before,
  .checkbox:not(:checked) + label:before {
    position: absolute;
    display: block;
    width: 36px;
    height: 36px;
    border-radius: 50%;
    color: goldenrod;
    background-color: #3a3a3a;
    font-family: 'unicons', sans-serif;
    content: '\eb4f';
    z-index: 20;
    top: -10px;
    left: -10px;
    line-height: 36px;
    text-align: center;
    font-size: 24px;
    transition: all 0.5s ease;
  }
  .checkbox:checked + label:before {
    transform: translateX(44px) rotate(-270deg);
  }

  .card-3d-wrap {
    position: relative;
    width: 440px;
    max-width: 100%;
    height: 400px;
    -webkit-transform-style: preserve-3d;
    transform-style: preserve-3d;
    perspective: 800px;
    margin-top: 60px;
  }
  .card-3d-wrapper {
    width: 100%;
    height: 100%;
    position:absolute;
    top: 0;
    left: 0;
    -webkit-transform-style: preserve-3d;
    transform-style: preserve-3d;
    transition: all 600ms ease-out;
  }
  .card-front,
  .card-back {
    width: 100%;
    height: 100%;
    background-color: #10100e;
    background-image: url('https://s3-us-west-2.amazonaws.com/s.cdpn.io/1462889/pat.svg');
    background-position: bottom center;
    background-repeat: no-repeat;
    background-size: 300%;
    position: absolute;
    border-radius: 6px;
    left: 0;
    top: 0;
    -webkit-transform-style: preserve-3d;
    transform-style: preserve-3d;
    -webkit-backface-visibility: hidden;
    -moz-backface-visibility: hidden;
    -o-backface-visibility: hidden;
    backface-visibility: hidden;
  }
  .card-back {
    transform: rotateY(180deg);
  }
  .checkbox:checked ~ .card-3d-wrap .card-3d-wrapper {
    transform: rotateY(180deg);
  }
  .center-wrap {
    position: absolute;
    width: 100%;
    padding: 0 35px;
    top: 50%;
    left: 0;
    transform: translate3d(0, -50%, 35px) perspective(100px);
    z-index: 20;
    display: block;
  }

  .form-group {
    position: relative;
    display: block;
    margin: 0;
    padding: 0;
  }
  .form-style {
    padding: 13px 20px 13px 55px;
    height: 48px;
    width: 100%;
    font-weight: 500;
    border-radius: 4px;
    font-size: 14px;
    line-height: 22px;
    letter-spacing: 1px;
    outline: none;
    color: #c4c3ca;
    background-color: #1f2029;
    border: none;
    -webkit-transition: all 200ms linear;
    transition: all 200ms linear;
    box-shadow: 0 4px 8px 0 rgba(21,21,21,.2);
  }
  .form-style:focus,
  .form-style:active {
    border: none;
    outline: none;
    box-shadow: 0 4px 8px 0 rgba(21,21,21,.2);
  }
  .input-icon {
    position: absolute;
    top: 0;
    left: 18px;
    height: 48px;
    font-size: 24px;
    line-height: 48px;
    text-align: left;
    color: goldenrod;
    -webkit-transition: all 200ms linear;
    transition: all 200ms linear;
  }

  .btn {
    border-radius: 4px;
    height: 44px;
    font-size: 13px;
    font-weight: 600;
    text-transform: uppercase;
    -webkit-transition : all 200ms linear;
    transition: all 200ms linear;
    padding: 0 30px;
    letter-spacing: 1px;
    display: -webkit-inline-flex;
    display: -ms-inline-flexbox;
    display: inline-flex;
    -webkit-align-items: center;
    -moz-align-items: center;
    -ms-align-items: center;
    align-items: center;
    -webkit-justify-content: center;
    -moz-justify-content: center;
    -ms-justify-content: center;
    justify-content: center;
    -ms-flex-pack: center;
    text-align: center;
    border: none;
    background-color: darkgoldenrod;
    color: #221a0c;
    box-shadow: 0 8px 24px 0 #302915;
    cursor: pointer;
  }
  .btn:active,
  .btn:focus {
    background-color: goldenrod;
    color: #302915;
  }
  .btn:hover {
    background-color: goldenrod;
    color: #302915;
  }

  .logo {
    position: absolute;
    top: 30px;
    right: 30px;
    display: block;
    z-index: 100;
    transition: all 250ms linear;
  }
  .logo img {
    height: 26px;
    width: auto;
    display: block;
  }

  .error-msg {
    color: #ff7675;
    font-size: 12px;
    font-weight: 500;
    display: block;
    text-align: left;
    margin-top: 5px;
    padding-left: 55px;
    animation: fadeIn 0.3s ease-in;
  }

  .input-error {
    border: 1px solid #ff7675 !important;
    box-shadow: 0 4px 8px 0 rgba(255, 118, 117, 0.2);
  }

  @keyframes fadeIn {
    from { opacity: 0; transform: translateY(-5px); }
    to { opacity: 1; transform: translateY(0); }
  }
</style>