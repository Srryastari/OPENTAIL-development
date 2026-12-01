#include "panel_zone_protocol.h"
#include <string.h>

unsigned ot_pz_cfg_chunk_limit(uint16_t mtu){
    if(mtu<OT_PZ_TX_MIN_ATT_MTU)return 0u;
    const unsigned room=mtu-3u-OT_PZ_CFG_HEADER_BYTES;
    return room<OT_PZ_CFG_MAX_CHUNK?room:OT_PZ_CFG_MAX_CHUNK;
}

unsigned ot_pz_cfg_read_count(uint16_t mtu,uint16_t offset,unsigned requested){
    if(offset>=OT_PZ_MAX_WIRE_BYTES||requested==0u||requested>ot_pz_cfg_chunk_limit(mtu))
        return 0u;
    const unsigned remaining=OT_PZ_MAX_WIRE_BYTES-offset;
    return requested<remaining?requested:remaining;
}

bool ot_pz_tx_write_status_capacity(uint8_t status[OT_PZ_TX_STATUS_V2_BYTES],
    bool idle,const ot_pz_output_t *output,uint16_t session_capacity){
    if(!status||(idle&&!output))return false;
    const uint16_t pixels=idle?output->active_pixels:session_capacity;
    status[10]=(uint8_t)pixels;
    status[11]=(uint8_t)(pixels>>8);
    return true;
}

static uint32_t tx_crc32(const uint8_t *data,size_t length){
    uint32_t crc=0xffffffffu;
    for(size_t i=0;i<length;i++){
        crc^=data[i];
        for(unsigned bit=0;bit<8u;bit++)
            crc=(crc>>1)^((crc&1u)?0xedb88320u:0u);
    }
    return ~crc;
}
bool ot_pz_tx_parse_control(const uint8_t *p,size_t n,
                            ot_pz_tx_control_packet_t *out){
    if(!p||!out||n<2u||p[0]!=OT_PZ_TX_MAGIC)return false;
    ot_pz_tx_control_packet_t parsed={0};
    parsed.opcode=p[1];
    if(parsed.opcode==OT_PZ_TX_OP_BEGIN){
        if(n!=8u||p[2]>=OT_PZ_OUTPUTS)return false;
        parsed.lane=p[2];
        parsed.base_revision=(uint16_t)(p[3]|((uint16_t)p[4]<<8));
        parsed.pixel_capacity=(uint16_t)(p[5]|((uint16_t)p[6]<<8));
        parsed.schema_version=p[7];
        if(parsed.base_revision==0u||parsed.pixel_capacity==0u||
           parsed.schema_version==0u)return false;
    }else if(parsed.opcode==OT_PZ_TX_OP_COMMIT){
        if(n!=11u||p[2]>=OT_PZ_OUTPUTS)return false;
        parsed.lane=p[2];
        parsed.session_id=(uint32_t)p[3]|((uint32_t)p[4]<<8)|
            ((uint32_t)p[5]<<16)|((uint32_t)p[6]<<24);
        parsed.candidate_crc32=(uint32_t)p[7]|((uint32_t)p[8]<<8)|
            ((uint32_t)p[9]<<16)|((uint32_t)p[10]<<24);
        if(parsed.session_id==0u)return false;
    }else if(parsed.opcode==OT_PZ_TX_OP_CANCEL||
             parsed.opcode==OT_PZ_TX_OP_HEARTBEAT){
        if(n!=7u||p[2]>=OT_PZ_OUTPUTS)return false;
        parsed.lane=p[2];
        parsed.session_id=(uint32_t)p[3]|((uint32_t)p[4]<<8)|
            ((uint32_t)p[5]<<16)|((uint32_t)p[6]<<24);
        if(parsed.session_id==0u)return false;
    }else{
        return false;
    }
    *out=parsed;
    return true;
}
bool ot_pz_tx_parse_update(const uint8_t *p,size_t n,uint16_t mtu,
                           ot_pz_tx_update_packet_t *out){
    if(!p||!out||mtu<OT_PZ_TX_MIN_ATT_MTU||
       n<OT_PZ_TX_UPDATE_HEADER_BYTES+OT_PZ_TX_DESCRIPTOR_BYTES||
       n>(size_t)mtu-3u||p[0]!=OT_PZ_TX_MAGIC||p[1]!=OT_PZ_TX_OP_UPDATE||
       p[2]>=OT_PZ_OUTPUTS||
       (p[3]==0u&&p[4]==0u&&p[5]==0u&&p[6]==0u))
        return false;
    const size_t descriptor_bytes=n-OT_PZ_TX_UPDATE_HEADER_BYTES;
    if(descriptor_bytes%OT_PZ_TX_DESCRIPTOR_BYTES!=0u)return false;
    const size_t count=descriptor_bytes/OT_PZ_TX_DESCRIPTOR_BYTES;
    const size_t mtu_count=((size_t)mtu-3u-OT_PZ_TX_UPDATE_HEADER_BYTES)/
                           OT_PZ_TX_DESCRIPTOR_BYTES;
    if(count==0u||count>OT_PZ_TX_MAX_DESCRIPTORS||count>mtu_count)return false;
    ot_pz_tx_update_packet_t parsed={0};
    parsed.lane=p[2];
    parsed.session_id=(uint32_t)p[3]|((uint32_t)p[4]<<8)|
        ((uint32_t)p[5]<<16)|((uint32_t)p[6]<<24);
    parsed.sequence=(uint32_t)p[7]|((uint32_t)p[8]<<8)|
        ((uint32_t)p[9]<<16)|((uint32_t)p[10]<<24);
    if(parsed.session_id==0u||parsed.sequence==0u)return false;
    parsed.packet_crc32=tx_crc32(p,n);
    parsed.descriptor_count=count;
    for(size_t i=0;i<count;i++){
        const uint8_t *d=p+OT_PZ_TX_UPDATE_HEADER_BYTES+
                         i*OT_PZ_TX_DESCRIPTOR_BYTES;
        ot_pz_range_update_t *u=&parsed.descriptors[i];
        u->panel_id=d[0];u->zone_id=d[1];u->range_id=d[2];
        u->start=(uint16_t)(d[3]|((uint16_t)d[4]<<8));
        u->count=(uint16_t)(d[5]|((uint16_t)d[6]<<8));
        u->role_flags=d[7];
    }
    *out=parsed;
    return true;
}
ot_pz_tx_sequence_result_t ot_pz_tx_sequence_check(bool has_last,
    uint32_t last_sequence,uint32_t last_crc,uint32_t sequence,uint32_t crc){
    if(sequence==0u)return OT_PZ_TX_SEQUENCE_STALE;
    if(!has_last)return sequence==1u?OT_PZ_TX_SEQUENCE_NEW:
                                      OT_PZ_TX_SEQUENCE_GAP;
    if(sequence==last_sequence)
        return crc==last_crc?OT_PZ_TX_SEQUENCE_DUPLICATE:
                             OT_PZ_TX_SEQUENCE_CONFLICT;

    /* Sequence zero is reserved. Measure forward distance on the nonzero
     * uint32 ring so UINT32_MAX -> 1 is a contiguous successor. */
    const uint32_t forward=sequence>last_sequence?
        sequence-last_sequence:(UINT32_MAX-last_sequence)+sequence;
    if(forward==1u)return OT_PZ_TX_SEQUENCE_NEW;
    if(forward<0x80000000u)return OT_PZ_TX_SEQUENCE_GAP;
    return OT_PZ_TX_SEQUENCE_OUT_OF_ORDER;
}

ot_pz_tx_update_admission_t ot_pz_tx_update_admit(bool committing,
    bool sequence_sync_fault,bool has_last,uint32_t last_sequence,
    uint32_t last_crc,uint32_t sequence,uint32_t crc){
    if(committing)return OT_PZ_TX_UPDATE_REJECT_COMMITTING;
    if(sequence_sync_fault)return OT_PZ_TX_UPDATE_REJECT_SYNC_REQUIRED;
    switch(ot_pz_tx_sequence_check(has_last,last_sequence,last_crc,sequence,crc)){
        case OT_PZ_TX_SEQUENCE_NEW:return OT_PZ_TX_UPDATE_ACCEPT;
        case OT_PZ_TX_SEQUENCE_DUPLICATE:return OT_PZ_TX_UPDATE_REJECT_DUPLICATE;
        case OT_PZ_TX_SEQUENCE_GAP:return OT_PZ_TX_UPDATE_REJECT_GAP;
        case OT_PZ_TX_SEQUENCE_OUT_OF_ORDER:return OT_PZ_TX_UPDATE_REJECT_OUT_OF_ORDER;
        case OT_PZ_TX_SEQUENCE_CONFLICT:return OT_PZ_TX_UPDATE_REJECT_CONFLICT;
        default:return OT_PZ_TX_UPDATE_REJECT_STALE;
    }
}
