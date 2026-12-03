# Inventario del laboratorio de audio v8

Mochy Music, GPL-3.0, revisión `fda4661`. Rutas relativas a `ui/screens/audiolab/`. La tabla de equivalencias y exclusiones vive en [AGENT.md](../../AGENT.md).

| Archivo | Función | Recursos que consulta |
|---|---|---|
| `AudioFxPictures.kt` | Dibuja el medidor, la sala espacial, Atmos, el disco de velocidad y la curva exponencial. | Sin literales de recursos |
| `AudioFxScreen.kt` | Compone las tarjetas, ajustes de dinámica, espacialidad, normalización, velocidad y curva. | `atmos_streaming_note`, `audio_normalization`, `fx_amount`, `fx_atmos_decoder`, `fx_atmos_needs_android`, `fx_atmos_not_on_phone`, `fx_atmos_spatializer`, `fx_atmos_sub`, `fx_atmos_title`, `fx_atmos_yes`, `fx_boost`, `fx_compression`, `fx_compression_note`, `fx_curve`, `fx_curve_exponential`, `fx_curve_gentle`, `fx_curve_steep`, `fx_even_out_sub`, `fx_head_shadow`, `fx_loudness_gentle`, `fx_loudness_max`, `fx_loudness_night`, `fx_loudness_punchy`, `fx_loudness_sub`, `fx_loudness_title`, `fx_mode_crossfeed`, `fx_mode_speakers`, `fx_mono_sub`, `fx_mono_title`, `fx_pitch`, `fx_pitch_follows`, `fx_pitch_stays`, `fx_preamp`, `fx_preserve_pitch`, `fx_preserve_pitch_sub`, `fx_replaygain`, `fx_replaygain_note`, `fx_reset`, `fx_rg_album`, `fx_rg_track`, `fx_semitones`, `fx_spatial_sub`, `fx_spatial_title`, `fx_speaker_angle`, `fx_speakers_note`, `fx_speed`, `fx_speed_nightcore`, `fx_speed_normal`, `fx_speed_slowed`, `fx_speed_slowed_reverb`, `fx_speed_title`, `fx_state_not_available`, `fx_state_off`, `fx_state_on`, `fx_state_unknown`, `fx_title_audio`, `fx_volume_limit`, `fx_volume_note`, `fx_volume_sub`, `fx_volume_title`, `fx_xf_light`, `fx_xf_natural`, `fx_xf_strong`, `stage_spatial_note` |
| `AudioLabKit.kt` | Tarjeta de radio 26 dp, escenario de radio 18 dp, chips, controles y reloj de animación. | Sin literales de recursos |
| `AudioLabPage.kt` | Encabezado, navegación atrás y desplazamiento sobre la cabecera. | `lab_back` |
| `AudioLabScreen.kt` | Entradas de ecualizador, efectos, calidad, transiciones y AudioPass. | `audiopass_hub_title`, `audiopass_kind_usb`, `audiopass_status_bluetooth`, `audiopass_status_none`, `lab_audio_effect`, `lab_audio_quality`, `lab_effects_and_more`, `lab_equalizer`, `lab_quality_apple_music`, `lab_quality_auto`, `lab_quality_high`, `lab_quality_low`, `lab_quality_medium`, `lab_quality_monochrome`, `lab_quality_youtube`, `lab_status_all_off`, `lab_status_custom`, `lab_status_off`, `lab_transition`, `lab_transition_auto`, `lab_transition_crossmix`, `lab_transition_manual`, `lab_transition_off` |
| `AudioPassScreen.kt` | parte 2 · Diagnóstico de salida y controles de DAC. | `audiopass_beta`, `audiopass_blocker_equalizer`, `audiopass_blocker_fx`, `audiopass_blocker_lossy`, `audiopass_blocker_lossy_direct`, `audiopass_blocker_normalization`, `audiopass_blocker_silence`, `audiopass_blocker_speed`, `audiopass_blocker_transitions`, `audiopass_blocker_volume`, `audiopass_blockers_button`, `audiopass_blockers_clear_title`, `audiopass_blockers_restore`, `audiopass_blockers_title`, `audiopass_bt_better`, `audiopass_bt_developer_off`, `audiopass_bt_ldac_low`, `audiopass_bt_lossless`, `audiopass_bt_open_developer`, `audiopass_bt_permission`, `audiopass_bt_permission_hint`, `audiopass_bt_reencoded`, `audiopass_bt_unknown_hint`, `audiopass_dac_volume`, `audiopass_dac_volume_desc`, `audiopass_exclusive`, `audiopass_fixed_volume`, `audiopass_fixed_volume_desc`, `audiopass_hires`, `audiopass_info_also`, `audiopass_info_bitperfect`, `audiopass_info_codec`, `audiopass_info_dac`, `audiopass_info_headphones`, `audiopass_info_id`, `audiopass_info_maker`, `audiopass_info_mic`, `audiopass_info_mixer`, `audiopass_info_output`, `audiopass_info_power`, `audiopass_info_quality`, `audiopass_info_takes`, `audiopass_info_usb`, `audiopass_joined`, `audiopass_kind_speaker`, `audiopass_kind_usb`, `audiopass_mode_bit_perfect`, `audiopass_mode_bit_perfect_desc`, `audiopass_mode_direct_usb`, `audiopass_mode_direct_usb_desc`, `audiopass_mode_exclusive_dac`, `audiopass_mode_exclusive_dac_desc`, `audiopass_mode_exclusive_usb`, `audiopass_mode_exclusive_usb_desc`, `audiopass_mode_needs`, `audiopass_mode_song_rate`, `audiopass_mode_song_rate_desc`, `audiopass_modes`, `audiopass_now_bitperfect`, `audiopass_now_fell`, `audiopass_now_inexact`, `audiopass_now_untouched`, `audiopass_now_waiting`, `audiopass_options`, `audiopass_passthrough`, `audiopass_passthrough_desc`, `audiopass_prefer_usb`, `audiopass_resampler`, `audiopass_resampler_desc`, `audiopass_status_bluetooth`, `audiopass_status_connected`, `audiopass_status_driven`, `audiopass_status_label`, `audiopass_status_none`, `audiopass_status_none_hint`, `audiopass_status_wired`, `audiopass_title_first`, `audiopass_title_second`, `audiopass_usb_driver`, `audiopass_usb_driver_desc`, `audiopass_usb_driver_libusb`, `audiopass_usb_driver_mochy`, `audiopass_usb_no_dac`, `audiopass_usb_permission`, `audiopass_usb_permission_hint`, `audiopass_usb_title`, `audiopass_value_adaptive`, `audiopass_value_any_rate`, `audiopass_value_bits`, `audiopass_value_db`, `audiopass_value_firmware`, `audiopass_value_jack`, `audiopass_value_kbps`, `audiopass_value_khz`, `audiopass_value_le_audio`, `audiopass_value_needs_14`, `audiopass_value_no`, `audiopass_value_not_offered`, `audiopass_value_power`, `audiopass_value_uac`, `audiopass_value_uac_async`, `audiopass_value_unknown`, `audiopass_value_yes` |
| `AudioQualityScreen.kt` | parte 2 · Calidad y proveedores para streaming y descargas. | `aq_desc_auto`, `aq_desc_high`, `aq_desc_low`, `aq_desc_medium`, `aq_desc_monochrome_lossless`, `aq_dl_desc_high`, `aq_dl_desc_low`, `aq_dl_desc_medium`, `aq_fmt_adaptive`, `aq_fmt_high`, `aq_fmt_low`, `aq_fmt_medium`, `aq_module_settings`, `aq_nothing_on`, `aq_quality_auto`, `aq_quality_high`, `aq_quality_lossless`, `aq_quality_low`, `aq_quality_medium`, `aq_section_download`, `aq_section_provider`, `aq_section_streaming`, `aq_status_not_installed`, `aq_status_off_tap`, `aq_status_on`, `aq_status_sign_in`, `aq_status_sign_in_again`, `aq_title_first`, `aq_title_second`, `aq_turn_provider_on`, `aq_youtube_status_off`, `aq_youtube_status_off_none`, `aq_youtube_status_on`, `aq_youtube_tier`, `quality_download_footnote`, `quality_download_order`, `quality_download_order_footnote`, `quality_download_order_youtube`, `quality_module_stream`, `quality_provider_footnote` |
| `EightDAudioCard.kt` | Indicador orbital, tres presets, velocidad, profundidad y reverberación. | `eight_d_description`, `eight_d_preset_balanced`, `eight_d_preset_chill`, `eight_d_preset_extreme`, `eight_d_reset`, `eight_d_room_large`, `eight_d_room_medium`, `eight_d_room_reverb`, `eight_d_room_small`, `eight_d_rotation_speed`, `eight_d_rotation_value`, `eight_d_spatial_depth`, `eight_d_title` |
| `FxCardStack.kt` | Abanico de tres tarjetas; rota cada 3200 ms o al tocar. | `lab_effect_loudness`, `lab_effect_mono`, `lab_effect_playback`, `lab_effect_reverb`, `lab_effect_spatial`, `lab_effect_stage`, `lab_effect_surround`, `lab_effect_volume`, `lab_fx_and_other`, `lab_fx_on`, `lab_fx_position` |
| `FxPresets.kt` | Presets nombrados para el conjunto de efectos. | `edit`, `fx_presets`, `preset_sheet_new` |
| `LabHeaderCard.kt` | Marco inclinado de 128 × 186 dp con espectro y nombre del efecto. | Sin literales de recursos |
| `LabVisualizer.kt` | FFT con bandas logarítmicas y onda de reposo. | Sin literales de recursos |
| `PassBlockersOffer.kt` | parte 2 · Oferta de suspender bloqueos para conservar la ruta limpia. | `audiopass_blockers_button`, `audiopass_offer_body`, `audiopass_offer_keep`, `audiopass_offer_title` |
| `PresetSheet.kt` | Crear, renombrar y eliminar presets con validación de nombres. | `delete`, `eqx_delete_title`, `eqx_save_preset_hint`, `eqx_title`, `fx_preset_hint`, `fx_presets_place`, `preset_delete_body`, `preset_sheet_delete`, `preset_sheet_edit`, `preset_sheet_name`, `preset_sheet_new`, `preset_sheet_ok`, `preset_sheet_taken` |
| `ProviderOrder.kt` | parte 2 · Reordenar proveedores con arrastre. | Sin literales de recursos |
| `ReverbCard.kt` | Ocho salas, controles de mezcla y animación de reflejos en la pared. | `fx_damping`, `fx_dry`, `fx_fine_tune`, `fx_low_cut`, `fx_mix`, `fx_pre_delay`, `fx_reverb_bathroom`, `fx_reverb_cathedral`, `fx_reverb_custom`, `fx_reverb_dream`, `fx_reverb_hall`, `fx_reverb_plate`, `fx_reverb_room`, `fx_reverb_stadium`, `fx_reverb_studio`, `fx_reverb_sub`, `fx_reverb_title`, `fx_room_size`, `fx_wet`, `fx_width` |
| `mixer/AddEffectSheet.kt` | parte 2 · Añadir efectos y cargar programas. | `mixer_add_scripts`, `mixer_add_title`, `mixer_from_module`, `mixer_new_script`, `mixer_open_script` |
| `mixer/BusScreen.kt` | parte 2 · Canal de entrada, foco, envíos, color y cadena. | `mixer_add_effect`, `mixer_bus_colour`, `mixer_bus_focus`, `mixer_bus_input`, `mixer_bus_name`, `mixer_bus_name_hint`, `mixer_bus_settings`, `mixer_card_title`, `mixer_effects`, `mixer_focus_all`, `mixer_focus_centre`, `mixer_focus_left`, `mixer_focus_lfe`, `mixer_focus_mid`, `mixer_focus_rear`, `mixer_focus_right`, `mixer_focus_side`, `mixer_focus_surround`, `mixer_focus_top_front`, `mixer_focus_top_rear`, `mixer_master`, `mixer_new_script`, `mixer_remove_bus`, `mixer_routing`, `mixer_script_unreadable`, `mixer_send_to` |
| `mixer/DecayGraph.kt` | parte 2 · Curvas de decaimiento por frecuencia. | `mixer_decay_bass`, `mixer_decay_long`, `mixer_decay_treble`, `mixer_decay_whole` |
| `mixer/FxKnobControl.kt` | parte 2 · Control continuo de parámetros. | Sin literales de recursos |
| `mixer/LiveprogEditorScreen.kt` | parte 2 · Editar, comprobar, aplicar y guardar scripts. | `liveprog_apply`, `liveprog_builds`, `liveprog_check`, `liveprog_name_hint`, `liveprog_no_knobs`, `liveprog_page_title`, `liveprog_save_file`, `liveprog_saved`, `liveprog_unsaved`, `mixer_card_title`, `mixer_problem_compile` |
| `mixer/MixerCard.kt` | parte 2 · Acceso al mezclador. | `mixer_card_title`, `mixer_open` |
| `mixer/MixerMeters.kt` | parte 2 · Medidores de buses. | Sin literales de recursos |
| `mixer/MixerScreen.kt` | parte 2 · Mezclas guardadas y medidores de sonoridad. | `mixer_back_audio_fx`, `mixer_buses`, `mixer_card_title`, `mixer_delete_mix`, `mixer_loudness`, `mixer_loudness_reset`, `mixer_lufs_integrated`, `mixer_lufs_momentary`, `mixer_lufs_range`, `mixer_lufs_short`, `mixer_mixes`, `mixer_rename_mix`, `mixer_reset_mix`, `mixer_save_mix`, `mixer_save_mix_hint`, `mixer_switch`, `mixer_true_peak` |
| `mixer/MixerStrips.kt` | parte 2 · Fader, paneo, mute, solo y efectos por tira. | `mixer_add_bus`, `mixer_fader_label`, `mixer_mute`, `mixer_mute_label`, `mixer_pan_label`, `mixer_solo`, `mixer_solo_label`, `mixer_strip_fx`, `mixer_strip_fx_count`, `mixer_takes_song` |
| `mixer/SlotCard.kt` | parte 2 · Editar, reordenar, retirar y diagnosticar una ranura. | `mixer_console_empty`, `mixer_console_hide`, `mixer_console_show`, `mixer_edit_script`, `mixer_move_down`, `mixer_move_up`, `mixer_problem_compile`, `mixer_problem_memory`, `mixer_problem_no_sample`, `mixer_problem_numbers`, `mixer_problem_other`, `mixer_problem_resume`, `mixer_problem_slow`, `mixer_remove_effect`, `mixer_slot_missing`, `mixer_slot_missing_body` |
| `stage/StageAddSheet.kt` | parte 2 · Añadir fuentes hasta el límite. | `stage_add_count`, `stage_add_full`, `stage_add_title` |
| `stage/StageCard.kt` | parte 2 · Acceso al escenario. | `stage_card_sub`, `stage_card_title`, `stage_open` |
| `stage/StageDrawing.kt` | parte 2 · Geometría y dibujo de objetos. | Sin literales de recursos |
| `stage/StagePanels.kt` | parte 2 · Posición, orientación, nivel, solo, mute y retirada. | `stage_axis_depth`, `stage_axis_height`, `stage_axis_side`, `stage_card_title`, `stage_facing`, `stage_facing_ahead`, `stage_facing_left`, `stage_facing_right`, `stage_level`, `stage_meters_back`, `stage_meters_front`, `stage_meters_left`, `stage_meters_right`, `stage_meters_up`, `stage_middle`, `stage_mute`, `stage_remove`, `stage_solo`, `stage_source_numbered`, `stage_toggle_sub`, `stage_width`, `stage_you` |
| `stage/StageRoom.kt` | parte 2 · Manipular la vista y las fuentes de sala. | `stage_add`, `stage_reset_view`, `stage_room_hint`, `stage_source_ambience`, `stage_source_center`, `stage_source_left`, `stage_source_numbered`, `stage_source_right`, `stage_source_sub`, `stage_source_vocal` |
| `stage/StageScene.kt` | parte 2 · Proyección del escenario. | Sin literales de recursos |
| `stage/StageScreen.kt` | parte 2 · Salida, materiales, presets y respuesta de sala. | `stage_credit`, `stage_kind_headphones`, `stage_kind_speaker`, `stage_on_speakers`, `stage_output`, `stage_output_bluetooth`, `stage_output_guessed`, `stage_output_hdmi`, `stage_output_level`, `stage_output_phone`, `stage_output_reset`, `stage_output_set`, `stage_output_usb`, `stage_output_wired`, `stage_presets`, `stage_room`, `stage_room_amount`, `stage_room_size`, `stage_room_size_value`, `stage_speakers_3d`, `stage_speakers_note`, `stage_speakers_off`, `stage_speakers_stereo`, `stage_surround_note`, `stage_title_first`, `stage_title_second`, `stage_walls_concrete`, `stage_walls_soft`, `stage_walls_wood` |

## Recursos solicitados

En esta revisión no hay claves con prefijo literal `audiolab_`. La interfaz utiliza sobre todo `lab_`, `fx_` y `eqx_`. Las claves encontradas por los otros dos prefijos están en los XML siguientes de `res/values/`. La última columna conserva el texto de referencia para distinguir etiquetas de acciones y estados.

| XML | Identificador | Texto original |
|---|---|---|
| `audiopass_strings.xml` | `audiopass_hub_title` | Audio Pass |
| `audiopass_strings.xml` | `audiopass_title_first` | Dac\'s |
| `audiopass_strings.xml` | `audiopass_title_second` | stuff |
| `audiopass_strings.xml` | `audiopass_joined` | %1$s · %2$s |
| `audiopass_strings.xml` | `audiopass_status_label` | status |
| `audiopass_strings.xml` | `audiopass_status_connected` | Connected |
| `audiopass_strings.xml` | `audiopass_status_driven` | Driven by Mochy |
| `audiopass_strings.xml` | `audiopass_status_bluetooth` | Bluetooth |
| `audiopass_strings.xml` | `audiopass_status_wired` | Headphones |
| `audiopass_strings.xml` | `audiopass_status_none` | Not connected |
| `audiopass_strings.xml` | `audiopass_status_none_hint` | Plug in some USB DAC / connect your headphones. |
| `audiopass_strings.xml` | `audiopass_kind_usb` | USB DAC |
| `audiopass_strings.xml` | `audiopass_kind_speaker` | Phone speaker |
| `audiopass_strings.xml` | `audiopass_info_dac` | DAC |
| `audiopass_strings.xml` | `audiopass_info_maker` | Maker |
| `audiopass_strings.xml` | `audiopass_info_usb` | USB audio |
| `audiopass_strings.xml` | `audiopass_info_takes` | Takes |
| `audiopass_strings.xml` | `audiopass_info_bitperfect` | Bit-perfect |
| `audiopass_strings.xml` | `audiopass_info_mixer` | Android mixer |
| `audiopass_strings.xml` | `audiopass_info_id` | ID |
| `audiopass_strings.xml` | `audiopass_info_power` | Power |
| `audiopass_strings.xml` | `audiopass_info_mic` | Mic |
| `audiopass_strings.xml` | `audiopass_info_headphones` | Headphones |
| `audiopass_strings.xml` | `audiopass_info_codec` | Codec |
| `audiopass_strings.xml` | `audiopass_info_quality` | Quality |
| `audiopass_strings.xml` | `audiopass_info_also` | Also takes |
| `audiopass_strings.xml` | `audiopass_info_output` | Output |
| `audiopass_strings.xml` | `audiopass_info_playing` | Playing |
| `audiopass_strings.xml` | `audiopass_value_uac` | UAC %1$d |
| `audiopass_strings.xml` | `audiopass_value_uac_async` | UAC %1$d · runs on its own clock |
| `audiopass_strings.xml` | `audiopass_value_any_rate` | Any rate |
| `audiopass_strings.xml` | `audiopass_value_khz` | %1$s kHz |
| `audiopass_strings.xml` | `audiopass_value_bits` | %1$s-bit |
| `audiopass_strings.xml` | `audiopass_value_needs_14` | Needs Android 14 |
| `audiopass_strings.xml` | `audiopass_value_not_offered` | Not offered by this DAC |
| `audiopass_strings.xml` | `audiopass_value_power` | Asks for up to %1$d mA |
| `audiopass_strings.xml` | `audiopass_value_firmware` | %1$s · firmware %2$s |
| `audiopass_strings.xml` | `audiopass_value_yes` | Yes |
| `audiopass_strings.xml` | `audiopass_value_no` | No |
| `audiopass_strings.xml` | `audiopass_value_kbps` | %1$d kbps |
| `audiopass_strings.xml` | `audiopass_value_adaptive` | Adaptive |
| `audiopass_strings.xml` | `audiopass_value_jack` | Headphone jack |
| `audiopass_strings.xml` | `audiopass_value_le_audio` | LE Audio |
| `audiopass_strings.xml` | `audiopass_value_unknown` | Not shared by this phone yet |
| `audiopass_strings.xml` | `audiopass_bt_reencoded` | Bluetooth always re-encodes the music, so it\'s never bit-perfect. A better codec just loses less. |
| `audiopass_strings.xml` | `audiopass_bt_lossless` | aptX Lossless keeps CD quality while the signal is strong. |
| `audiopass_strings.xml` | `audiopass_bt_better` | Your headphones can use %1$s, but %2$s is playing now. You can switch in Developer options. |
| `audiopass_strings.xml` | `audiopass_bt_ldac_low` | LDAC is set to %1$s. 990 kbps sounds best when the phone is close by. |
| `audiopass_strings.xml` | `audiopass_bt_open_developer` | Open Developer options |
| `audiopass_strings.xml` | `audiopass_bt_developer_off` | Turn on Developer options first: tap Build number 7 times in About phone. |
| `audiopass_strings.xml` | `audiopass_bt_permission` | Show the codec |
| `audiopass_strings.xml` | `audiopass_bt_permission_hint` | Mochy needs the Nearby devices permission to see which codec your headphones use. |
| `audiopass_strings.xml` | `audiopass_bt_unknown_hint` | This phone doesn\'t tell apps the codec straight away. It shows up here as soon as it changes. |
| `audiopass_strings.xml` | `audiopass_options` | Optstions |
| `audiopass_strings.xml` | `audiopass_prefer_usb` | Use the DAC when connected |
| `audiopass_strings.xml` | `audiopass_hires` | Hi-res output (32-bit) |
| `audiopass_strings.xml` | `audiopass_exclusive` | Exclusibve stugf |
| `audiopass_strings.xml` | `audiopass_resampler` | Mochy own Hi-fi resampler |
| `audiopass_strings.xml` | `audiopass_resampler_desc` | Speaker and headphone jack only. Songs are brought to the phone\'s own rate with a cleaner filter than Android\'s. |
| `audiopass_strings.xml` | `audiopass_passthrough` | Bit-perfect passthrough |
| `audiopass_strings.xml` | `audiopass_passthrough_desc` | Songs reach the DAC as they are, without Android mixing or resampling them. |
| `audiopass_strings.xml` | `audiopass_modes` | Modes |
| `audiopass_strings.xml` | `audiopass_mode_song_rate` | Song\'s rate |
| `audiopass_strings.xml` | `audiopass_mode_song_rate_desc` | Android runs the DAC at each song\'s own rate. Effects keep working. |
| `audiopass_strings.xml` | `audiopass_mode_bit_perfect` | Bit-perfect |
| `audiopass_strings.xml` | `audiopass_mode_bit_perfect_desc` | Android hands every lossless song to the DAC untouched. |
| `audiopass_strings.xml` | `audiopass_mode_direct_usb` | Direct USB |
| `audiopass_strings.xml` | `audiopass_mode_direct_usb_desc` | Mochy drives the DAC itself on any Android and sets the volume on the DAC. Asks for USB access. |
| `audiopass_strings.xml` | `audiopass_mode_exclusive_usb` | Exclusive USB |
| `audiopass_strings.xml` | `audiopass_mode_exclusive_usb_desc` | The DAC opens just for Mochy at the song\'s rate. Not every phone allows it. |
| `audiopass_strings.xml` | `audiopass_mode_exclusive_dac` | Built-in DAC |
| `audiopass_strings.xml` | `audiopass_mode_exclusive_dac_desc` | For music players with their own DAC: the headphone jack opens just for Mochy. |
| `audiopass_strings.xml` | `audiopass_mode_needs` | Needs Android %1$s |
| `audiopass_strings.xml` | `audiopass_blockers_title` | Bit-perfect waits until these are off |
| `audiopass_strings.xml` | `audiopass_blockers_clear_title` | Nothing\'s in the way |
| `audiopass_strings.xml` | `audiopass_blockers_button` | Turn these off |
| `audiopass_strings.xml` | `audiopass_blocker_equalizer` | Equalizer |
| `audiopass_strings.xml` | `audiopass_blocker_fx` | Audio FX |
| `audiopass_strings.xml` | `audiopass_blocker_volume` | Volume below 100% |
| `audiopass_strings.xml` | `audiopass_blocker_normalization` | Even out songs (normalization) |
| `audiopass_strings.xml` | `audiopass_blocker_speed` | Speed or pitch changed |
| `audiopass_strings.xml` | `audiopass_blocker_transitions` | Crossfade or a fade effect |
| `audiopass_strings.xml` | `audiopass_blocker_silence` | Skip silence or haptics |
| `audiopass_strings.xml` | `audiopass_blocker_lossy` | Lossy songs (YouTube, Apple Music) always play the normal way. |
| `audiopass_strings.xml` | `audiopass_now_bitperfect` | Bit-perfect to %1$s · %2$s kHz · %3$s-bit |
| `audiopass_strings.xml` | `audiopass_now_untouched` | Untouched to %1$s · %2$s kHz · %3$s-bit. The song itself was compressed before it got here. |
| `audiopass_strings.xml` | `audiopass_now_inexact` | Reaching %1$s unchanged, but this song\'s samples were already rounded before Mochy got them. |
| `audiopass_strings.xml` | `audiopass_now_waiting` | Its Ready rn. The next song it can take -> straight intto the dac. |
| `audiopass_strings.xml` | `audiopass_now_fell` | A %1$s kHz %2$s-bit song couldn\'t open the DAC this way, so it plays the normal way. |
| `audiopass_strings.xml` | `audiopass_usb_title` | Direct USB |
| `audiopass_strings.xml` | `audiopass_usb_permission` | Allow USB access |
| `audiopass_strings.xml` | `audiopass_usb_permission_hint` | Android asks each time the DAC is plugged in. Until you allow it, songs play the normal way. |
| `audiopass_strings.xml` | `audiopass_usb_no_dac` | Plug in a USB DAC and Mochy takes it from here. |
| `audiopass_strings.xml` | `audiopass_fixed_volume` | DACs without a volume of their own |
| `audiopass_strings.xml` | `audiopass_fixed_volume_desc` | Plays them at full scale, so only their own knob turns them down. This can be very loud with sensitive headphones. |
| `audiopass_strings.xml` | `audiopass_usb_driver` | USB driver |
| `audiopass_strings.xml` | `audiopass_usb_driver_mochy` | Mochy\'s own |
| `audiopass_strings.xml` | `audiopass_usb_driver_libusb` | libusb |
| `audiopass_strings.xml` | `audiopass_usb_driver_desc` | Mochy\'s own talks to the DAC directly. libusb is the open source library many USB audio players use; try it if a DAC clicks, stays silent or won\'t start, then switch back if it\'s no better. |
| `audiopass_strings.xml` | `audiopass_dac_volume` | DAC volume |
| `audiopass_strings.xml` | `audiopass_dac_volume_desc` | Set on the DAC itself, so the music isn\'t scaled. The volume keys move it too. |
| `audiopass_strings.xml` | `audiopass_value_db` | %1$s dB |
| `audiopass_strings.xml` | `audiopass_blocker_lossy_direct` | Lossy songs go to the DAC untouched too. They were only compressed before they got here. |
| `audiopass_strings.xml` | `audiopass_blockers_restore` | Turn these back on |
| `audiopass_strings.xml` | `audiopass_beta` | BETA |
| `audiopass_strings.xml` | `audiopass_stat_label` | Passthrough |
| `audiopass_strings.xml` | `audiopass_stat_off` | Off, songs go through Android\'s mixer |
| `audiopass_strings.xml` | `audiopass_stat_song_rate` | Song\'s rate: Android still mixes the sound |
| `audiopass_strings.xml` | `audiopass_stat_old_android` | This mode needs Android %1$s |
| `audiopass_strings.xml` | `audiopass_stat_blocked` | Waiting until these are off: %1$s |
| `audiopass_strings.xml` | `audiopass_stat_skip_busy` | The other song in a crossfade has the DAC right now |
| `audiopass_strings.xml` | `audiopass_stat_skip_format` | This song\'s format can\'t go straight to the DAC |
| `audiopass_strings.xml` | `audiopass_stat_skip_lossy` | Lossy songs play the normal way in this mode |
| `audiopass_strings.xml` | `audiopass_stat_skip_decoded_16` | This song started before passthrough was on, so it was already cut to 16-bit. The next one goes straight to the DAC |
| `audiopass_strings.xml` | `audiopass_stat_skip_fell` | This rate and bit depth couldn\'t open the DAC earlier, so it plays the normal way |
| `audiopass_strings.xml` | `audiopass_stat_skip_no_dac` | No DAC found for this mode. Plug it in or pick another mode |
| `audiopass_strings.xml` | `audiopass_stat_skip_no_access` | Mochy can\'t use the DAC yet. Tap Allow USB access on the Audio Pass page |
| `audiopass_strings.xml` | `audiopass_stat_skip_dac_cant` | Your DAC has no setting for this song\'s rate and bit depth |
| `audiopass_strings.xml` | `audiopass_stat_unknown` | On, but this song played the normal way |
| `audiopass_strings.xml` | `audiopass_offer_title` | A few things are in the way |
| `audiopass_strings.xml` | `audiopass_offer_body` | Passthrough only takes songs while nothing changes the sound. These are on right now: |
| `audiopass_strings.xml` | `audiopass_offer_keep` | Keep them on |
| `mochy_strings.xml` | `equalizer_desc` | Adjust the audio equalizer |
| `mochy_strings.xml` | `equalizer_header` | Equalizer |

## Procesado de referencia

`eq/AudioLabStore.kt` calcula tono como 2 elevado a semitonos/12 o igual a la velocidad. `eq/ReverbSettings.kt` define los ocho presets. En `eq/audio/`, `ReverbAudioProcessor.kt` combina peines y difusores por canal, `EightDAudioProcessor.kt` rota el panorama y `LoudnessAudioProcessor.kt` usa una envolvente enlazada. `AudioTap.kt` alimenta el FFT sin abrir el micrófono. En Ondara la mezcla entra en el limitador común antes de cuantizar.
