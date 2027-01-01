import { defineStore } from 'pinia'
import { ref, computed, watch } from 'vue'
import { supabase } from '@/lib/api/supabase'
import type { AuthChangeEvent, User, Session } from '@supabase/supabase-js'

export const useAuthStore = defineStore('auth', () => {
    const user = ref<User | null>(null)
    const session = ref<Session | null>(null)
    const accountVersion = ref(0)
    watch(() => user.value?.id, () => { accountVersion.value++ }, { flush: 'sync' })
    const isInitialized = ref(false)
    let initializationPromise: Promise<void> | null = null

    const isAuthenticated = computed(() => !!user.value)

    const initializeAuth = (): Promise<void> => {
        if (isInitialized.value) {
            return Promise.resolve()
        }

        if (!initializationPromise) {
            initializationPromise = (async () => {
                const { data, error } = await supabase.auth.getSession()
                if (error) throw error

                session.value = data.session
                user.value = data.session?.user || null

                supabase.auth.onAuthStateChange((_event: AuthChangeEvent, currentSession: Session | null) => {
                    session.value = currentSession
                    user.value = currentSession?.user || null
                })

                isInitialized.value = true
            })().finally(() => {
                initializationPromise = null
            })
        }

        return initializationPromise
    }

    // Inscription
    const signUp = async (email: string, password: string, nickname: string) => {
        // On passe le username dans "options.data" pour que le Trigger SQL le récupère
        const { error } = await supabase.auth.signUp({
            email,
            password,
            options: {
                data: {
                    username: nickname
                }
            }
        })
        if (error) throw error
        // Pas de redirection auto ici car souvent il faut valider l'email d'abord
    }

    // Connexion
    const signIn = async (loginIdentifier: string, password: string) => {
        let emailToUse = loginIdentifier

        const isEmail = loginIdentifier.includes('@')

        if (!isEmail) {
            // On cherche l'email associé au pseudo
            const { data, error } = await supabase
                .rpc('get_email_by_username', {
                    username_input: loginIdentifier
                })

            if (error) {
                console.error("Erreur RPC:", error)
                throw new Error("Erreur technique")
            }

            if (!data) {
                throw new Error('Pseudo introuvable')
            }
            emailToUse = data
        }

        const { data, error } = await supabase.auth.signInWithPassword({
            email: emailToUse,
            password
        })

        if (error) throw error

        session.value = data.session
        user.value = data.user
    }

    const signOut = async () => {
        const version = accountVersion.value
        await supabase.auth.signOut()
        if (version !== accountVersion.value) return
        user.value = null
        session.value = null
    }

    return { accountVersion, user, session, isAuthenticated, isInitialized, initializeAuth, signIn, signUp, signOut }
})