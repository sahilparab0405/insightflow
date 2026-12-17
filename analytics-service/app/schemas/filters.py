from typing import Literal

from pydantic import BaseModel, Field

FilterOperator = Literal[
    "equals",
    "not_equals",
    "greater",
    "less",
    "between",
    "in_list",
    "contains",
    "date_range",
]


class FilterRuleSchema(BaseModel):
    column: str = Field(min_length=1, max_length=255)
    operator: FilterOperator
    value: str = Field(min_length=1, max_length=1000)
    valueTo: str | None = Field(default=None, max_length=1000)
