package com.ai168.vedio.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;

/** 仅为工作流格式版本字段读取范围内的精确整数。 */
public final class ExactIntegerDeserializer extends StdDeserializer<Integer> {
    public ExactIntegerDeserializer() {
        super(Integer.class);
    }

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.currentToken().isNumeric()) {
            throw JsonMappingException.from(parser, "工作流版本字段必须为数值整数");
        }
        try {
            return parser.getDecimalValue().intValueExact();
        } catch (ArithmeticException exception) {
            throw JsonMappingException.from(parser, "工作流版本字段必须为范围内的精确整数", exception);
        }
    }

    @Override
    public Integer getNullValue(DeserializationContext context) throws JsonMappingException {
        throw JsonMappingException.from(context.getParser(), "工作流版本字段不能为 null");
    }
}
