package de.chrgroth.spotify.control.adapter.`in`.http.frontend

import de.chrgroth.spotify.control.adapter.`in`.http.frontend.i18n.Language
import de.chrgroth.spotify.control.domain.port.`in`.catalog.CatalogBrowserPort
import de.chrgroth.spotify.control.domain.port.`in`.catalog.FollowSuggestionsPort
import de.chrgroth.spotify.control.domain.port.`in`.notification.NotificationPort
import de.chrgroth.spotify.control.domain.port.`in`.playlist.PlaylistCheckPort
import de.chrgroth.spotify.control.domain.port.`in`.playlist.SingularityPort
import io.quarkus.qute.EngineBuilder
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.inject.Inject
import org.eclipse.microprofile.config.inject.ConfigProperty

@ApplicationScoped
@Suppress("Unused")
class AppTemplateGlobals(
  private val catalogBrowser: CatalogBrowserPort,
  private val followSuggestions: FollowSuggestionsPort,
  private val playlistChecks: PlaylistCheckPort,
  private val singularity: SingularityPort,
  private val notifications: NotificationPort,
) {

  @field:ConfigProperty(name = "quarkus.application.version")
  lateinit var version: String

  @field:ConfigProperty(name = "grafana.cloud.stack-url", defaultValue = "")
  lateinit var grafanaCloudStackUrl: String

  @Inject
  private lateinit var routingContext: RoutingContext

  fun onEngineBuilder(@Observes builder: EngineBuilder) {
    builder.addTemplateInstanceInitializer { instance ->
      instance.data("appBuildVersion", version)
      instance.data("grafanaCloudStackUrl", grafanaCloudStackUrl)
      // Qute also runs this initializer for every message bundle template ({msg:...} with parameters), i.e. once per
      // table row on list pages. Computed data is only evaluated when a template actually references the key (the
      // layout navbar), so message templates never trigger these lookups.
      instance.computedData("undecidedArtistCount") { catalogBrowser.getCatalogStats().undecidedArtistCount }
      instance.computedData("followSuggestionCount") { followSuggestions.getFollowSuggestionsView().let { it.followCandidates.size + it.unfollowCandidates.size } }
      // Only referenced by the Playlists segmented control (one read per page view), never by the shell.
      // Header bell of the shell.
      instance.computedData("unreadNotificationCount") { notifications.countUnread() }
      instance.computedData("openCheckCount") { playlistChecks.getCheckDashboard().checks.count { it.violations.isNotEmpty() } }
      instance.computedData("openChallengerCount") { singularity.countChallengerGroups() }
      val language = currentLanguage()
      instance.setLocale(language.locale)
      instance.data("currentLanguage", language.code)
    }
  }

  private fun currentLanguage(): Language {
    val cookieValue = runCatching { routingContext.request().getCookie(Language.COOKIE_NAME)?.value }.getOrNull()
    return Language.fromCode(cookieValue)
  }
}
