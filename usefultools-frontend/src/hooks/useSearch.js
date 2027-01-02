import { useCallback, useState } from 'react'
import { request } from '../api/apiClient'

/**
 * useSearch — Hook for tool discovery and search functionality.
 *
 * ── Purpose ──────────────────────────────────────────────────────────────
 * Provides stateful search and recommendation features for discovering tools.
 *
 * ── Features ─────────────────────────────────────────────────────────────
 * - Fuzzy search tools by name/description
 * - Get personalized tool recommendations based on usage
 * - Debounced search requests to avoid excessive API calls
 *
 * ── API Endpoints ────────────────────────────────────────────────────────
 * GET  /api/search/tools              - Search tools
 * GET  /api/search/recommendations    - Get recommendations
 *
 * ── Usage ────────────────────────────────────────────────────────────────
 *   const { search, searchResults, recommendations, loading } = useSearch(username)
 *   await search('calculator')
 *   await recommendations(5)
 */
export function useSearch(username) {
  const [searchResults, setSearchResults] = useState([])
  const [recommendations, setRecommendations] = useState([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState(null)

  /**
   * Searches for tools by query string.
   *
   * @param query Search query (minimum 1 character)
   * @returns Promise<Array> Array of matching tools sorted by relevance
   */
  const search = useCallback(
    async (query) => {
      if (!query || query.trim().length === 0) {
        setSearchResults([])
        return []
      }

      setLoading(true)
      setError(null)

      try {
        const params = new URLSearchParams({ q: query.trim() })
        const { status, data: json } = await request(`/search/tools?${params.toString()}`)

        if (status !== 200) {
          throw new Error(json.error || 'Search failed')
        }

        const results = json.data?.results || []
        setSearchResults(results)
        return results
      } catch (err) {
        const errorMessage = err instanceof Error ? err.message : 'Search error'
        setError(errorMessage)
        setSearchResults([])
        return []
      } finally {
        setLoading(false)
      }
    },
    []
  )

  /**
   * Gets personalized tool recommendations.
   *
   * @param limit Maximum number of recommendations (default: 5, max: 20)
   * @returns Promise<Array> Array of recommended tools
   */
  const getRecommendations = useCallback(
    async (limit = 5) => {
      setLoading(true)
      setError(null)

      try {
        const params = new URLSearchParams()
        if (username) params.append('username', username)
        if (limit) params.append('limit', Math.min(Math.max(limit, 1), 20))

        const { status, data: json } = await request(`/search/recommendations?${params.toString()}`)

        if (status !== 200) {
          throw new Error(json.error || 'Failed to fetch recommendations')
        }

        const recs = json.data?.recommendations || []
        setRecommendations(recs)
        return recs
      } catch (err) {
        const errorMessage = err instanceof Error ? err.message : 'Recommendation error'
        setError(errorMessage)
        setRecommendations([])
        return []
      } finally {
        setLoading(false)
      }
    },
    [username]
  )

  return {
    search,
    searchResults,
    recommendations,
    getRecommendations,
    loading,
    error,
  }
}
