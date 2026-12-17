@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.competitivewords.web

private fun registerGlobalBridge(
    init: (Double) -> String,
    loadLexicon: (String, String, String) -> String,
    newMatch: (String) -> String,
    getState: () -> String,
    previewMove: (String) -> String,
    playMove: (String) -> String,
    swapTiles: (String) -> String,
    passTurn: () -> String,
    resignMatch: () -> String,
    computeAiTurn: (Int) -> String,
    suggestHint: (Int) -> String,
    sortRack: (String) -> String,
    getBagTracker: () -> String,
    inspectSquare: (Int, Int) -> String,
    lookupWord: (String) -> String
): Unit = js(
    """{
        const api = {
            init,
            loadLexicon,
            newMatch,
            getState,
            previewMove,
            playMove,
            swapTiles,
            passTurn,
            resignMatch,
            computeAiTurn,
            suggestHint,
            sortRack,
            getBagTracker,
            inspectSquare,
            lookupWord
        };
        globalThis.cwWasm = api;
        if (typeof globalThis.dispatchEvent === 'function' && typeof CustomEvent === 'function') {
            globalThis.dispatchEvent(new CustomEvent('cw-wasm-ready', { detail: api }));
        }
    }"""
)

fun main() {
    registerGlobalBridge(
        init = WasmGameController::init,
        loadLexicon = WasmGameController::loadLexicon,
        newMatch = WasmGameController::newMatch,
        getState = WasmGameController::getState,
        previewMove = WasmGameController::previewMove,
        playMove = WasmGameController::playMove,
        swapTiles = WasmGameController::swapTiles,
        passTurn = WasmGameController::passTurn,
        resignMatch = WasmGameController::resignMatch,
        computeAiTurn = WasmGameController::computeAiTurn,
        suggestHint = WasmGameController::suggestHint,
        sortRack = WasmGameController::sortRack,
        getBagTracker = WasmGameController::getBagTracker,
        inspectSquare = WasmGameController::inspectSquare,
        lookupWord = WasmGameController::lookupWord
    )
}
