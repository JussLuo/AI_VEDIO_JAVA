package com.ai168.vedio.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;

/** 仅为工作流版本字段读取范围内的精确长整数。 */
public final class ExactLongDeserializer extends StdDeserializer<Long> {
    public ExactLongDeserializer() {
        super(Long.class);
    }

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.currentToken().isNumeric()) {
            throw JsonMappingException.from(parser, "工作流版本字段必须为数值整数");
        }
        try {
            return parser.getDecimalValue().longValueExact();
        } catch (ArithmeticException exception) {
            throw JsonMappingException.from(parser, "工作流版本字段必须为范围内的精确长整数", exception);
        }
    }

    @Override
    public Long getNullValue(DeserializationContext context) throws JsonMappingException {
        throw JsonMappingException.from(context.getParser(), "工作流版本字段不能为 null");
    }
}
