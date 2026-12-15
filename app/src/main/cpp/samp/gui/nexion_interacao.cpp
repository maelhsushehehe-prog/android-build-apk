#include "nexion_interacao.h"

#include "../main.h"
#include "../game/game.h"
#include "../game/RW/RenderWare.h"
#include "../net/netgame.h"
#include "../java/jniutil.h"

#include <cmath>
#include <vector>
#include <string>
#include <chrono>

extern CGame*         pGame;
extern CNetGame*      pNetGame;
extern CJavaWrapper*  pJavaWrapper;

// Offset da função CalcScreenCoors (igual ao usado em playertags.cpp)
// CSprite::CalcScreenCoors(CVector* world, CVector* out, float*, float*, bool, bool)
typedef void (*CalcScreenCoorsFn)(CVector*, CVector*, float*, float*, bool, bool);
static CalcScreenCoorsFn CalcScreenCoors()
{
    return reinterpret_cast<CalcScreenCoorsFn>(g_libGTASA + (VER_x32 ? 0x005C57E8 + 1 : 0x6E9DF8));
}

namespace NexionInteracao
{
    // ─── Estrutura interna de elemento ───────────────────────────────────────
    struct Elemento
    {
        int         id;
        float       x, y, z;
        std::string tipo;
    };

    // ─── Estado ──────────────────────────────────────────────────────────────
    static std::vector<Elemento> s_elementos;
    static int   s_elementoAtivoId = -1;   // id do elemento atualmente mostrado
    static bool  s_indicadorVisivel = false;
    static long long s_ultimoTickMs  = 0;

    // ─── Helpers ─────────────────────────────────────────────────────────────

    static long long NowMs()
    {
        using namespace std::chrono;
        return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
    }

    static float Dist3D(float ax, float ay, float az, float bx, float by, float bz)
    {
        float dx = ax - bx, dy = ay - by, dz = az - bz;
        return std::sqrt(dx*dx + dy*dy + dz*dz);
    }

    // Projeta posição 3D do mundo para pixels na tela.
    // Retorna true se o ponto está na frente da câmera.
    static bool WorldToScreen(float wx, float wy, float wz,
                              float displayW, float displayH,
                              float& outX, float& outY)
    {
        CVector world(wx, wy, wz);
        CVector screen;
        CalcScreenCoors()(&world, &screen, nullptr, nullptr, false, false);
        if (screen.z < 1.0f) return false;   // atrás da câmera

        // screen.x / screen.y já estão em espaço [0..displayW] x [0..displayH]
        // (a função CalcScreenCoors do GTA retorna coordenadas de tela reais)
        outX = screen.x;
        outY = screen.y;
        return true;
    }

    static void ChamarShowJava(float sx, float sy, const char* tipo, int elementoId)
    {
        if (!pJavaWrapper) return;
        pJavaWrapper->ShowIndicadorInteracaoComId(sx, sy, tipo, elementoId);
    }

    static void ChamarHideJava()
    {
        if (!pJavaWrapper) return;
        pJavaWrapper->HideIndicadorInteracao();
    }

    // ─── API pública ─────────────────────────────────────────────────────────

    void Register(int id, float x, float y, float z, const char* tipo)
    {
        // Evita duplicatas
        for (auto& el : s_elementos)
        {
            if (el.id == id)
            {
                el.x = x; el.y = y; el.z = z;
                if (tipo) el.tipo = tipo;
                return;
            }
        }
        s_elementos.push_back({ id, x, y, z, tipo ? tipo : "" });
    }

    void UpdatePos(int id, float x, float y, float z)
    {
        for (auto& el : s_elementos)
        {
            if (el.id == id) { el.x = x; el.y = y; el.z = z; return; }
        }
    }

    void Unregister(int id)
    {
        for (auto it = s_elementos.begin(); it != s_elementos.end(); ++it)
        {
            if (it->id == id)
            {
                s_elementos.erase(it);
                break;
            }
        }
        // Se era o elemento ativo, esconde o indicador
        if (s_elementoAtivoId == id)
        {
            s_elementoAtivoId = -1;
            if (s_indicadorVisivel)
            {
                s_indicadorVisivel = false;
                ChamarHideJava();
            }
        }
    }

    void UnregisterAll()
    {
        s_elementos.clear();
        s_elementoAtivoId = -1;
        if (s_indicadorVisivel)
        {
            s_indicadorVisivel = false;
            ChamarHideJava();
        }
    }

    void Tick(float displayW, float displayH)
    {
        // ── Throttle: só processa a cada kTickIntervalMs ──────────────────────
        const long long now = NowMs();
        if (now - s_ultimoTickMs < kTickIntervalMs) return;
        s_ultimoTickMs = now;

        // ── Precondições ─────────────────────────────────────────────────────
        if (!pGame || s_elementos.empty())
        {
            if (s_indicadorVisivel) { s_indicadorVisivel = false; ChamarHideJava(); }
            return;
        }

        CPlayerPed* pLocalPed = pGame->FindPlayerPed();
        if (!pLocalPed || !pLocalPed->m_pPed) return;

        const RwMatrix mat = pLocalPed->m_pPed->GetMatrix().ToRwMatrix();
        const float px = mat.pos.x, py = mat.pos.y, pz = mat.pos.z;

        // ── Encontra o elemento mais próximo dentro do raio ───────────────────
        const Elemento* melhor    = nullptr;
        float           melhorDist = kDistanciaMaxima + 1.0f;

        for (const auto& el : s_elementos)
        {
            const float dist = Dist3D(px, py, pz, el.x, el.y, el.z);
            if (dist <= kDistanciaMaxima && dist < melhorDist)
            {
                melhorDist = dist;
                melhor     = &el;
            }
        }

        // ── Sem elemento próximo: esconde ─────────────────────────────────────
        if (!melhor)
        {
            if (s_indicadorVisivel)
            {
                s_indicadorVisivel    = false;
                s_elementoAtivoId = -1;
                ChamarHideJava();
            }
            return;
        }

        // ── Projeta posição 3D → 2D e mostra ─────────────────────────────────
        float sx = 0.0f, sy = 0.0f;
        if (!WorldToScreen(melhor->x, melhor->y, melhor->z + 1.2f,
                           displayW, displayH, sx, sy))
        {
            // Elemento está atrás da câmera
            if (s_indicadorVisivel)
            {
                s_indicadorVisivel = false;
                ChamarHideJava();
            }
            return;
        }

        s_indicadorVisivel = true;
        s_elementoAtivoId  = melhor->id;
        ChamarShowJava(sx, sy, melhor->tipo.c_str(), melhor->id);
    }

} // namespace NexionInteracao
