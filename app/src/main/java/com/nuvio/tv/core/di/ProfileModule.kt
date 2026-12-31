package com.nuvio.tv.core.di

import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.tmdb.TmdbForkKeyStore
import dagger.Module
import dagger.Provides
import dagger.multibindings.IntoSet
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object ProfileModule {
    @Provides
    @IntoSet
    fun provideTmdbCredentialStore(store: TmdbForkKeyStore): ProfileScopedCredentialStore = store

    // ProfileDataStore, ProfileDataStoreFactory, and ProfileManager are all @Singleton
    // with @Inject constructors, so Hilt can provide them automatically.
    // This module exists as a marker and for any future explicit @Provides if needed.
}
