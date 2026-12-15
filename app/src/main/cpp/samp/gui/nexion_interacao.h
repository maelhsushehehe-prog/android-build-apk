#pragma once

#include <cstdint>

// =============================================================================
//  NexionInteracao — Sistema de indicador de interação por proximidade
//
//  Uso:
//    1. Registrar elementos interativos:
//         NexionInteracao::Register(id, x, y, z, tipo)   // tipo: "NPC", "VEICULO", etc.
//         NexionInteracao::Unregister(id)
//
//    2. Chamar Tick() a cada frame (dentro do render do gui.cpp):
//         NexionInteracao::Tick(displayWidth, displayHeight)
//
//  O sistema verifica distância do jogador, projeta a posição 3D → 2D e
//  chama showIndicadorInteracao / hideIndicadorInteracao no Java via JNI.
// =============================================================================

namespace NexionInteracao
{
    // Distância máxima de detecção (metros). Pode ser alterada em runtime.
    constexpr float kDistanciaMaxima = 3.0f;

    // Intervalo de tick em ms — evita calcular todo frame (padrão: 100ms = 10x/s)
    constexpr long long kTickIntervalMs = 100LL;

    // Registra um elemento interativo.
    // @param id    identificador único (qualquer inteiro positivo)
    // @param x,y,z posição no mundo GTA
    // @param tipo  label exibido no indicador ("NPC", "VEICULO", "OBJETO", "")
    void Register(int id, float x, float y, float z, const char* tipo);

    // Atualiza posição de um elemento já registrado (para elementos móveis).
    void UpdatePos(int id, float x, float y, float z);

    // Remove um elemento registrado.
    void Unregister(int id);

    // Remove todos os elementos registrados.
    void UnregisterAll();

    // Deve ser chamado a cada frame no render do gui.cpp.
    // displayW/displayH = dimensões da tela em pixels.
    void Tick(float displayW, float displayH);
}
