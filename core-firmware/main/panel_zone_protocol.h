#pragma once
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include "panel_zone.h"

/* Panel CFG offset commands retain their five-byte header. A legacy read
 * implicitly requests 15 bytes. Bit 5 allows an explicit larger count. */
#define OT_PZ_CFG_CAP_WIDE_CHUNKS 0x20u
#define OT_PZ_CFG_CAP_RESIZE_UPDATE 0x40u
#define OT_PZ_CFG_LEGACY_CHUNK 15u
#define OT_PZ_CFG_MAX_CHUNK 224u
#define OT_PZ_CFG_HEADER_BYTES 5u
unsigned ot_pz_cfg_chunk_limit(uint16_t mtu);
unsigned ot_pz_cfg_read_count(uint16_t mtu,uint16_t offset,unsigned requested);

#define OT_PZ_TX_MAGIC 0xfeu
#define OT_PZ_TX_OP_BEGIN 0x01u
#define OT_PZ_TX_OP_UPDATE 0x02u
#define OT_PZ_TX_OP_COMMIT 0x03u
#define OT_PZ_TX_OP_CANCEL 0x04u
#define OT_PZ_TX_OP_HEARTBEAT 0x05u
#define OT_PZ_TX_UPDATE_HEADER_BYTES 11u
#define OT_PZ_TX_DESCRIPTOR_BYTES 8u
#define OT_PZ_TX_MAX_DESCRIPTORS 4u
#define OT_PZ_TX_MIN_ATT_MTU 23u
#define OT_PZ_TX_STATUS_V2_VERSION 2u
#define OT_PZ_TX_STATUS_V2_BYTES 61u

/* Read-only transaction telemetry errors. Existing codes 0..4 are retained. */
#define OT_PZ_TX_ERROR_NONE 0u
#define OT_PZ_TX_ERROR_INVALID 1u
#define OT_PZ_TX_ERROR_BUSY 2u
#define OT_PZ_TX_ERROR_STALE 3u
#define OT_PZ_TX_ERROR_INTERNAL 4u
#define OT_PZ_TX_ERROR_COMMITTING_LOCKED 5u
#define OT_PZ_TX_ERROR_SEQUENCE_GAP 6u
#define OT_PZ_TX_ERROR_SEQUENCE_OUT_OF_ORDER 7u
#define OT_PZ_TX_ERROR_SEQUENCE_DUPLICATE 8u
#define OT_PZ_TX_ERROR_SEQUENCE_CONFLICT 9u
#define OT_PZ_TX_ERROR_SYNC_REQUIRED 10u

typedef struct {
    uint8_t lane;
    uint32_t session_id;
    uint32_t sequence;
    uint32_t packet_crc32;
    size_t descriptor_count;
    ot_pz_range_update_t descriptors[OT_PZ_TX_MAX_DESCRIPTORS];
} ot_pz_tx_update_packet_t;
typedef struct {
    uint8_t opcode;
    uint8_t lane;
    uint8_t schema_version;
    uint16_t base_revision;
    uint16_t pixel_capacity;
    uint32_t session_id;
    uint32_t candidate_crc32;
} ot_pz_tx_control_packet_t;

typedef enum {
    OT_PZ_TX_SEQUENCE_NEW=0,
    OT_PZ_TX_SEQUENCE_DUPLICATE,
    OT_PZ_TX_SEQUENCE_STALE,
    OT_PZ_TX_SEQUENCE_CONFLICT,
    OT_PZ_TX_SEQUENCE_GAP,
    OT_PZ_TX_SEQUENCE_OUT_OF_ORDER
} ot_pz_tx_sequence_result_t;

typedef enum {
    OT_PZ_TX_UPDATE_ACCEPT=0,
    OT_PZ_TX_UPDATE_REJECT_COMMITTING,
    OT_PZ_TX_UPDATE_REJECT_SYNC_REQUIRED,
    OT_PZ_TX_UPDATE_REJECT_DUPLICATE,
    OT_PZ_TX_UPDATE_REJECT_GAP,
    OT_PZ_TX_UPDATE_REJECT_OUT_OF_ORDER,
    OT_PZ_TX_UPDATE_REJECT_CONFLICT,
    OT_PZ_TX_UPDATE_REJECT_STALE
} ot_pz_tx_update_admission_t;

/* Status bytes 10..11 describe the committed lane while idle and the
 * negotiated session capacity for active or terminal preview reports. */
bool ot_pz_tx_write_status_capacity(uint8_t status[OT_PZ_TX_STATUS_V2_BYTES],
    bool idle,const ot_pz_output_t *output,uint16_t session_capacity);

/* Control packets: BEGIN is 8 bytes, COMMIT 11, CANCEL/HEARTBEAT 7.
 * UPDATE is intentionally parsed separately on the no-response characteristic. */
bool ot_pz_tx_parse_control(const uint8_t *packet,size_t length,
                            ot_pz_tx_control_packet_t *out);

/* UPDATE is [FE,02,lane,session_id:u32LE,sequence:u32LE,1..4 descriptors].
 * Descriptor = panel_id_low8:u8,zone_id_low8:u8,range_slot:u8,start:u16LE,
 * count:u16LE,role_flags:u8. The two IDs are low-byte aliases of the stable
 * 16-bit IDs in Panel v3 readback; zero is reserved. CORE resolves aliases
 * within the addressed lane and rejects ambiguous matches. The negotiated
 * resize extension reserves [0,0,0,0,0,countLE,0] for lane capacity;
 * the atomic candidate must still pass full geometry validation. New IDs use the
 * reserved 0x8000 (Panel) and 0x4000 (Zone) namespaces. Payload must fit one
 * ATT write command (ATT_MTU - 3). */
bool ot_pz_tx_parse_update(const uint8_t *packet,size_t length,uint16_t att_mtu,
                           ot_pz_tx_update_packet_t *out);
ot_pz_tx_sequence_result_t ot_pz_tx_sequence_check(bool has_last,
    uint32_t last_sequence,uint32_t last_packet_crc32,
    uint32_t sequence,uint32_t packet_crc32);

/* COMMITTING and a latched sequence fault are checked before sequence replay
 * classification. A delayed BLE packet can never pass this admission gate. */
ot_pz_tx_update_admission_t ot_pz_tx_update_admit(bool committing,
    bool sequence_sync_fault,bool has_last,uint32_t last_sequence,
    uint32_t last_packet_crc32,uint32_t sequence,uint32_t packet_crc32);
