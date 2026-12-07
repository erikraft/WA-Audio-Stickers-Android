package com.erikraft.soundstickers

import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportException

/** Turns Media3 export failures into actionable Portuguese messages. */
@UnstableApi
internal object ExportErrors {
    fun describe(exception: ExportException): String {
        val explanation = when (exception.errorCode) {
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            ExportException.ERROR_CODE_DECODER_INIT_FAILED ->
                "O aparelho não consegue decodificar este arquivo de vídeo. Tente outro vídeo ou converta-o antes."

            ExportException.ERROR_CODE_DECODING_FAILED ->
                "O vídeo não pôde ser lido até o fim. O arquivo pode estar corrompido ou incompleto."

            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
            ExportException.ERROR_CODE_ENCODING_FAILED ->
                "O aparelho não consegue codificar MP4 com esta configuração. Tente um FPS menor ou outro arquivo."

            ExportException.ERROR_CODE_MUXING_FAILED,
            ExportException.ERROR_CODE_MUXING_TIMEOUT,
            ExportException.ERROR_CODE_MUXING_APPEND ->
                "Falha ao gravar o arquivo MP4. Verifique o espaço livre no aparelho e tente novamente."

            ExportException.ERROR_CODE_IO_NO_PERMISSION ->
                "O app perdeu o acesso ao arquivo selecionado. Escolha o arquivo novamente."

            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                "O arquivo selecionado não foi encontrado. Ele pode ter sido movido ou apagado."

            ExportException.ERROR_CODE_IO_UNSPECIFIED,
            ExportException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ->
                "Falha ao ler o arquivo selecionado. Tente selecioná-lo novamente."

            ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ->
                "Falha ao processar os quadros do vídeo. Tente outro arquivo ou um FPS menor."

            ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED ->
                "Falha ao processar o áudio. Tente outra faixa ou mantenha o áudio original."

            ExportException.ERROR_CODE_FAILED_RUNTIME_CHECK ->
                "O Media3 rejeitou a composição do clipe. Ajuste o recorte ou o áudio e tente novamente."

            else -> "Não foi possível renderizar o clipe neste aparelho."
        }

        val detail = exception.message
            ?.take(180)
            ?.takeIf { it.isNotBlank() }
        return if (detail == null) explanation else "$explanation\n\nDetalhe técnico: $detail"
    }
}
